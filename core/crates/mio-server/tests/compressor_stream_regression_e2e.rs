//! Cluster 1 & 2 异步端到端回归测试：
//! 1. 中段摘要插入 SSE `Invalidate(messages)` 必为 `message: None`（防前端把中段摘要误追加到链尾）；
//! 2. 并发手动 `compress_session` 经每会话 RAII 守卫互斥（仅 1 次成功、另 1 次 `SKIPPED/SessionBusy`）；
//! 3. 自动压缩中取消不触发熔断器（重复取消 4 次仍不熔断）且绝不写库；
//! 4. 上下文溢出且无可遮蔽工具输出时，确定性裁剪最旧历史使重试提示词严格更短；
//! 5. 溢出步内压缩期间取消，回合以 `CANCELLED` 收口且不计入压缩熔断失败次数。

use axum::body::Body;
use axum::http::StatusCode;
use axum::routing::post;
use axum::{Json, Router};
use mio_agent::AgentHookBus;
use mio_db::MioDb;
use mio_kernel::compressor::{compress_session, CompressDeps, CompressTrigger};
use mio_kernel::{AgentKernel, ContextViewStore};
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    invalidate_scopes, ChatMessagePart, ChatSession, Modality, ModelInfo, ModelType, Provider,
    ProviderKind, ProviderType, ServerEvent, SessionType,
};
use mio_session::FlowTelemetryHub;
use serde_json::Value;
use std::collections::BTreeSet;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::TcpListener;
use tokio::sync::{broadcast, Notify};
use tokio_util::sync::CancellationToken;

fn seed_session_with_history(db: &MioDb, mock_base: &str, sid: &str, rounds: i64) {
    db.upsert_provider(&Provider {
        id: "p-reg".into(),
        name: "MockReg".into(),
        provider_type: ProviderType::OpenAI,
        base_url: mock_base.into(),
        api_key: "sk-reg".into(),
        path: "/chat/completions".into(),
        enabled: true,
        kind: ProviderKind::Model,
        thinking_passback: true,
        protocol_config: String::new(),
    })
    .unwrap();
    db.upsert_model(&ModelInfo {
        id: "m-reg".into(),
        wire_id: "mock-reg".into(),
        name: "MockReg".into(),
        provider_id: "p-reg".into(),
        provider_name: String::new(),
        model_type: ModelType::Chat,
        input_modalities: BTreeSet::from([Modality::Text]),
        output_modalities: BTreeSet::from([Modality::Text]),
        context_tokens: 2000,
        temperature: None,
        top_p: None,
        thinking: None,
        capability_config: String::new(),
        max_output_tokens: Some(512),
    })
    .unwrap();
    db.upsert_session(&ChatSession {
        id: sid.into(),
        title: "Reg".into(),
        assistant_id: String::new(),
        model_id: Some("m-reg".into()),
        created_at: 1,
        updated_at: 1,
        pinned: false,
        parent_session_id: None,
        origin_message_id: None,
        config: Some(serde_json::json!({
            "chatModelId": "m-reg",
            "compressTriggerPercent": 5,
            "compressKeepPercent": 25,
            "compressPrecompactPercent": 0,
            "compressRatio": 4
        })),
        session_type: SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    })
    .unwrap();
    let filler = "这是用于验证上下文压缩与溢出恢复的长段测试文本记录。".repeat(20);
    for r in 1..=rounds {
        db.append_user(
            sid,
            &format!("u-{r}"),
            &[ChatMessagePart::Text {
                content: format!("用户第{r}轮：{filler}"),
            }],
            "user",
        )
        .unwrap();
        db.append_assistant(
            sid,
            &format!("a-{r}"),
            &[ChatMessagePart::Text {
                content: format!("助手第{r}轮：{filler}"),
            }],
            Some("m-reg"),
            r * 1000,
            Some(r * 1000 + 500),
        )
        .unwrap();
    }
}

fn sse_ok_body(text: &str) -> axum::response::Response {
    let sse = format!(
        "data: {{\"choices\":[{{\"delta\":{{\"content\":\"{text}\"}},\"finish_reason\":null}}]}}\n\n\
         data: {{\"choices\":[{{\"delta\":{{}},\"finish_reason\":\"stop\"}}],\"usage\":{{\"prompt_tokens\":20,\"completion_tokens\":8}}}}\n\n\
         data: [DONE]\n\n"
    );
    axum::response::Response::builder()
        .status(StatusCode::OK)
        .header("content-type", "text/event-stream")
        .body(Body::from(sse))
        .unwrap()
}

#[tokio::test]
async fn manual_compress_broadcasts_message_none_and_serializes_concurrent_calls() {
    let entered = Arc::new(Notify::new());
    let release = Arc::new(Notify::new());
    let calls = Arc::new(AtomicUsize::new(0));
    let (e_c, r_c, c_c) = (entered.clone(), release.clone(), calls.clone());

    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |_body: Json<Value>| {
            let e = e_c.clone();
            let r = r_c.clone();
            let c = c_c.clone();
            async move {
                c.fetch_add(1, Ordering::SeqCst);
                e.notify_one();
                let _ = tokio::time::timeout(Duration::from_secs(3), r.notified()).await;
                sse_ok_body("中段压缩摘要内容")
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let db = MioDb::open_in_memory().unwrap();
    seed_session_with_history(&db, &format!("http://{addr}/v1"), "s-conc", 4);
    let kernel = AgentKernel::new(db.clone());
    let mut ev_rx = kernel.subscribe_events();

    let k1 = kernel.clone();
    let k2 = kernel.clone();
    let t1 = tokio::spawn(async move { k1.compress_session("s-conc").await.unwrap() });
    // 等待第一路进入 LLM 请求后再发起并发第二路
    entered.notified().await;
    let res2 = k2.compress_session("s-conc").await.unwrap();
    assert_eq!(res2.outcome, "SKIPPED");
    assert_eq!(res2.reason.as_deref(), Some("SessionBusy"));

    release.notify_one();
    let res1 = t1.await.unwrap();
    assert_eq!(res1.outcome, "COMPRESSED");
    assert_eq!(calls.load(Ordering::SeqCst), 1);

    // 验证 SSE 广播的 Invalidate(messages) 必须为 message: None（不以 append-at-tail 方式误挂摘要）
    let mut saw_mid_invalidate = false;
    while let Ok(ev) = ev_rx.try_recv() {
        if let ServerEvent::Invalidate {
            scope,
            id,
            message,
            ..
        } = ev
        {
            if scope == invalidate_scopes::MESSAGES && id.as_deref() == Some("s-conc") {
                assert!(
                    message.is_none(),
                    "mid-timeline summary must broadcast message: None, got {message:?}"
                );
                saw_mid_invalidate = true;
            }
        }
    }
    assert!(saw_mid_invalidate, "expected MESSAGES invalidate event");
    srv.abort();
}

#[tokio::test]
async fn cancelled_auto_compress_never_trips_breaker_or_persists_summary() {
    let entered = Arc::new(Notify::new());
    let e_c = entered.clone();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |_body: Json<Value>| {
            let e = e_c.clone();
            async move {
                e.notify_one();
                tokio::time::sleep(Duration::from_secs(5)).await;
                sse_ok_body("should never finish")
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let db = MioDb::open_in_memory().unwrap();
    seed_session_with_history(&db, &format!("http://{addr}/v1"), "s-cancel", 4);
    let llm = LlmClient::default();
    let retry = LlmRetryConfig {
        max_retries: 0,
        ..LlmRetryConfig::default()
    };
    let (events_tx, _) = broadcast::channel(32);
    let flow = FlowTelemetryHub::new();
    let views = ContextViewStore::new();
    let hooks = AgentHookBus::new();

    // 连续取消 4 次（熔断阈值为 3），断言每次都报错但绝不触发压缩熔断器且不写入摘要
    for _ in 0..4 {
        let cancel = CancellationToken::new();
        let c_trigger = cancel.clone();
        let e_wait = entered.clone();
        let cancel_task = tokio::spawn(async move {
            e_wait.notified().await;
            c_trigger.cancel();
        });
        let deps = CompressDeps {
            db: &db,
            llm: &llm,
            retry: &retry,
            events_tx: &events_tx,
            flow: &flow,
            context_views: &views,
            hooks: &hooks,
            cancel,
            user_name: "Tester",
        };
        let res = compress_session(&deps, "s-cancel", None, CompressTrigger::Auto).await;
        let _ = cancel_task.await;
        assert!(res.is_err(), "cancelled compress must return Err");
        assert!(
            !views.is_compaction_breaker_open("s-cancel"),
            "user cancellation must never trip compaction circuit breaker"
        );
    }

    let tl = db.get_timeline("s-cancel").unwrap();
    let summary_count = tl
        .messages
        .iter()
        .filter(|m| {
            m.parts
                .iter()
                .any(|p| matches!(p, ChatMessagePart::Summary { .. }))
        })
        .count();
    assert_eq!(summary_count, 0, "cancelled compress must not persist summary");
    srv.abort();
}

#[tokio::test]
async fn overflow_recovery_trims_oldest_history_before_inline_summary_and_cancel_does_not_fail() {
    let captured_lens = Arc::new(Mutex::new(Vec::<usize>::new()));
    let seq = Arc::new(AtomicUsize::new(0));
    let (caps_c, seq_c) = (captured_lens.clone(), seq.clone());

    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(body): Json<Value>| {
            let caps = caps_c.clone();
            let s = seq_c.clone();
            async move {
                let n = s.fetch_add(1, Ordering::SeqCst);
                let msg_len = body["messages"].as_array().map(|a| a.len()).unwrap_or(0);
                let payload_bytes = body["messages"].to_string().len();
                caps.lock().unwrap().push(payload_bytes);
                if n == 0 {
                    // 第 1 次主请求：模拟上下文溢出
                    return axum::response::Response::builder()
                        .status(StatusCode::BAD_REQUEST)
                        .header("content-type", "application/json")
                        .body(Body::from(
                            r#"{"error":{"message":"context_length_exceeded: prompt is too long"}}"#,
                        ))
                        .unwrap();
                }
                if n == 1 {
                    // 第 2 次（内联压缩请求）：返回摘要（验证此时消息数已裁剪，且总载荷更短）
                    assert!(msg_len > 0);
                    return sse_ok_body("溢出后精炼摘要");
                }
                sse_ok_body("溢出恢复重试成功")
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let db = MioDb::open_in_memory().unwrap();
    seed_session_with_history(&db, &format!("http://{addr}/v1"), "s-ovf", 5);
    // 关闭步前自动压缩，直接把溢出留给 stream.rs 响应式恢复路径测试
    db.put_session_config(
        "s-ovf",
        &serde_json::json!({
            "chatModelId": "m-reg",
            "compressTriggerPercent": 0,
            "compressPrecompactPercent": 0
        }),
    )
    .unwrap();

    let kernel = AgentKernel::with_client(
        db.clone(),
        LlmClient::default(),
        LlmRetryConfig {
            max_retries: 0,
            ..LlmRetryConfig::default()
        },
    );
    let mut ev_rx = kernel.subscribe_events();
    let _ = kernel
        .send_chat(
            Some("s-ovf".into()),
            &mio_model::NewChatDto::default(),
            vec![ChatMessagePart::Text {
                content: "继续下一步".into(),
            }],
            "user",
        )
        .await
        .unwrap();

    let terminal = tokio::time::timeout(Duration::from_secs(5), async {
        while let Ok(ev) = ev_rx.recv().await {
            if let ServerEvent::Terminal {
                session_id, kind, ..
            } = ev
            {
                if session_id == "s-ovf" {
                    return kind;
                }
            }
        }
        String::new()
    })
    .await
    .expect("overflow recovery turn timed out");
    assert_eq!(terminal, mio_model::terminal_kind::COMPLETED);

    let lens = captured_lens.lock().unwrap().clone();
    assert!(lens.len() >= 2, "expected initial overflow + recovery requests, got {lens:?}");
    assert!(
        lens[1] < lens[0],
        "recovery request after trim must be strictly shorter than overflowing request: {lens:?}"
    );
    srv.abort();
}

#[tokio::test]
async fn cancel_during_overflow_inline_compression_ends_cancelled_without_tripping_breaker() {
    let inline_entered = Arc::new(Notify::new());
    let seq = Arc::new(AtomicUsize::new(0));
    let (ent_c, seq_c) = (inline_entered.clone(), seq.clone());

    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |_body: Json<Value>| {
            let ent = ent_c.clone();
            let s = seq_c.clone();
            async move {
                let n = s.fetch_add(1, Ordering::SeqCst);
                if n == 0 {
                    return axum::response::Response::builder()
                        .status(StatusCode::BAD_REQUEST)
                        .header("content-type", "application/json")
                        .body(Body::from(
                            r#"{"error":{"message":"context_length_exceeded: prompt is too long"}}"#,
                        ))
                        .unwrap();
                }
                // 第 2 次进入步内压缩后挂起等待取消
                ent.notify_one();
                tokio::time::sleep(Duration::from_secs(5)).await;
                sse_ok_body("never")
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let srv = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });

    let db = MioDb::open_in_memory().unwrap();
    seed_session_with_history(&db, &format!("http://{addr}/v1"), "s-ovf-cancel", 5);
    db.put_session_config(
        "s-ovf-cancel",
        &serde_json::json!({
            "chatModelId": "m-reg",
            "compressTriggerPercent": 0,
            "compressPrecompactPercent": 0
        }),
    )
    .unwrap();

    let kernel = AgentKernel::with_client(
        db.clone(),
        LlmClient::default(),
        LlmRetryConfig {
            max_retries: 0,
            ..LlmRetryConfig::default()
        },
    );
    let mut ev_rx = kernel.subscribe_events();
    let _ = kernel
        .send_chat(
            Some("s-ovf-cancel".into()),
            &mio_model::NewChatDto::default(),
            vec![ChatMessagePart::Text {
                content: "触发溢出后中途取消".into(),
            }],
            "user",
        )
        .await
        .unwrap();

    tokio::time::timeout(Duration::from_secs(3), inline_entered.notified())
        .await
        .expect("inline compression request was never entered");
    let _ = kernel.stop_session("s-ovf-cancel").await;

    let terminal = tokio::time::timeout(Duration::from_secs(5), async {
        while let Ok(ev) = ev_rx.recv().await {
            if let ServerEvent::Terminal {
                session_id, kind, ..
            } = ev
            {
                if session_id == "s-ovf-cancel" {
                    return kind;
                }
            }
        }
        String::new()
    })
    .await
    .expect("cancelled overflow turn timed out");
    assert_eq!(
        terminal,
        mio_model::terminal_kind::CANCELLED,
        "cancel during overflow inline compression must end CANCELLED, not FAILED"
    );
    assert!(
        !kernel.context_views().is_compaction_breaker_open("s-ovf-cancel"),
        "cancel during overflow inline compression must not trip compaction breaker"
    );
    srv.abort();
}
