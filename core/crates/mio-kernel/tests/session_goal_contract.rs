//! BUG-0016 会话目标线协议与重试 `LiveState` 保留目标正反例契约测试：
//! 1. 校验 `SessionGoal::to_json()` 严格输出双核协议 camelCase 字段（`text`/`status`/`turnCount`/`maxTurns`/`completedAt?`），
//!    绝不输出旧前端错误字段（`id`/`title`/`description`/`progress`），且 `max_turns=0` 不被误夹为 1；
//! 2. 校验 `GoalStore` 全状态迁移（`ACTIVE` / `COMPLETED` / `STOPPED` / `EXHAUSTED`）与反例幂等守卫；
//! 3. 校验 `runner/stream.rs` 发生 LLM 瞬态重试时广播的 `ServerEvent::LiveState` 完整保留当前会话目标，
//!    而在无目标会话重试时仍发出 `goal: None` 且序列化省略 `goal` 键。

use mio_db::MioDb;
use mio_kernel::{AgentKernel, GoalStore, SessionGoal};
use mio_llm::{LlmClient, LlmRetryConfig};
use mio_model::{
    message_source, ChatMessagePart, ModelInfo, NewChatDto, Provider, ProviderType, ServerEvent,
};
use serde_json::Value;
use std::collections::BTreeSet;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::broadcast;

async fn spawn_flaky_once_sse_llm() -> (String, Arc<AtomicUsize>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind mock llm");
    let addr = listener.local_addr().expect("local addr");
    let hits = Arc::new(AtomicUsize::new(0));
    let hits_srv = hits.clone();
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let attempt = hits_srv.fetch_add(1, Ordering::SeqCst);
            tokio::spawn(async move {
                let mut buf = [0u8; 4096];
                let _ = tokio::time::timeout(Duration::from_millis(200), stream.read(&mut buf)).await;
                if attempt == 0 {
                    let resp = concat!(
                        "HTTP/1.1 503 Service Unavailable\r\n",
                        "Content-Type: application/json\r\n",
                        "Retry-After: 0\r\n",
                        "Content-Length: 32\r\n",
                        "Connection: close\r\n\r\n",
                        "{\"error\":{\"message\":\"overload\"}}"
                    );
                    let _ = stream.write_all(resp.as_bytes()).await;
                    let _ = stream.flush().await;
                    return;
                }
                let head = concat!(
                    "HTTP/1.1 200 OK\r\n",
                    "Content-Type: text/event-stream\r\n",
                    "Cache-Control: no-cache\r\n",
                    "Connection: close\r\n\r\n"
                );
                let c1 = "data: {\"id\":\"cmpl-retry\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"重试成功完成\"},\"finish_reason\":null}]}\n\n";
                let c2 = "data: {\"id\":\"cmpl-retry\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                let _ = stream.write_all(head.as_bytes()).await;
                let _ = stream.write_all(c1.as_bytes()).await;
                let _ = stream.write_all(c2.as_bytes()).await;
                let _ = stream.flush().await;
            });
        }
    });
    (format!("http://{addr}/v1"), hits)
}

fn seed_provider_and_model(kernel: &AgentKernel, base_url: &str) {
    let provider = Provider {
        id: "p-goal-retry".to_string(),
        name: "Mock Retry OpenAI".to_string(),
        provider_type: ProviderType::OpenAI,
        base_url: base_url.to_string(),
        api_key: "sk-mock".to_string(),
        path: String::new(),
        enabled: true,
        kind: Default::default(),
        thinking_passback: true,
        protocol_config: String::new(),
    };
    let model: ModelInfo = serde_json::from_value(serde_json::json!({
        "id": "m-goal-retry",
        "wireId": "mio-mock-retry",
        "name": "Mio Mock Retry",
        "providerId": "p-goal-retry",
        "type": "CHAT"
    }))
    .expect("valid model json");
    kernel.db().upsert_provider(&provider).expect("upsert provider");
    kernel.db().upsert_model(&model).expect("upsert model");
}

fn fast_retry_kernel() -> AgentKernel {
    AgentKernel::with_client(
        MioDb::open_in_memory().expect("in-memory db"),
        LlmClient::default(),
        LlmRetryConfig {
            max_retries: 2,
            backoff_base_ms: 10,
            backoff_cap_ms: 20,
            ..LlmRetryConfig::default()
        },
    )
}

#[test]
fn session_goal_to_json_keys_and_goal_store_lifecycle_contract() {
    let active = SessionGoal {
        text: "验证 max_turns=0 无硬上限".into(),
        status: "ACTIVE".into(),
        turn_count: 0,
        max_turns: 0,
        completed_at: None,
    };
    assert!(active.should_continue(), "max_turns=0 表示无硬上限，必须继续续跑");

    let active_json = active.to_json();
    let active_obj = active_json.as_object().expect("goal json object");
    let active_keys: BTreeSet<&str> = active_obj.keys().map(String::as_str).collect();
    assert_eq!(
        active_keys,
        BTreeSet::from(["text", "status", "turnCount", "maxTurns"]),
        "ACTIVE 目标必须仅包含双核 camelCase 4 键，省略 completedAt 且绝不出现旧字段"
    );
    assert_eq!(active_obj["text"], "验证 max_turns=0 无硬上限");
    assert_eq!(active_obj["status"], "ACTIVE");
    assert_eq!(active_obj["turnCount"], 0);
    assert_eq!(active_obj["maxTurns"], 0);
    for forbidden in ["id", "title", "description", "progress", "completedAt"] {
        assert!(!active_obj.contains_key(forbidden), "unexpected key `{forbidden}`");
    }

    // 终态目标序列化带 completedAt，且 should_continue 为 false
    let (tx, mut rx) = broadcast::channel(32);
    let store = GoalStore::new(tx);

    // 负数 max_turns 归 0（无上限），绝不被误夹成 1
    let g_unbounded = store.set_active("s-unbounded", "无限续跑目标".into(), -3);
    assert_eq!(g_unbounded.max_turns, 0);
    assert!(store.advance_for_next_turn("s-unbounded").is_some());
    assert_eq!(store.get("s-unbounded").unwrap().turn_count, 1);

    let done = store.complete("s-unbounded").expect("complete active goal");
    assert_eq!(done.status, "COMPLETED");
    assert!(done.completed_at.is_some());
    assert!(!done.should_continue());
    let done_json = done.to_json();
    let done_keys: BTreeSet<&str> = done_json
        .as_object()
        .unwrap()
        .keys()
        .map(String::as_str)
        .collect();
    assert_eq!(
        done_keys,
        BTreeSet::from(["text", "status", "turnCount", "maxTurns", "completedAt"])
    );

    // 反例：已 COMPLETED 的目标调用 stop 不得改写状态
    store.stop("s-unbounded");
    assert_eq!(store.get("s-unbounded").unwrap().status, "COMPLETED");

    // 有上限目标耗尽后进入 EXHAUSTED，并在 LiveState 中广播
    let g_bounded = store.set_active("s-bounded", "两轮目标".into(), 2);
    assert_eq!(g_bounded.max_turns, 2);
    assert!(store.advance_for_next_turn("s-bounded").is_some());
    assert!(store.advance_for_next_turn("s-bounded").is_none());
    let exhausted = store.get("s-bounded").unwrap();
    assert_eq!(exhausted.status, "EXHAUSTED");
    assert_eq!(exhausted.turn_count, 2);
    assert!(exhausted.completed_at.is_some());
    assert!(!exhausted.should_continue());

    // 验证广播队列包含最新 EXHAUSTED LiveState
    let mut saw_exhausted = false;
    while let Ok(ev) = rx.try_recv() {
        if let ServerEvent::LiveState {
            session_id,
            goal: Some(g),
            ..
        } = ev
        {
            if session_id == "s-bounded" && g.get("status") == Some(&Value::String("EXHAUSTED".into())) {
                saw_exhausted = true;
            }
        }
    }
    assert!(saw_exhausted, "EXHAUSTED 状态必须通过 LiveState 广播");
}

#[tokio::test]
async fn retry_live_state_preserves_active_goal_and_omits_goal_when_absent() {
    // 1. 正例：会话存在 ACTIVE 目标时，LLM 503 退避重试发出的 LiveState 必须完整保留 goal
    let (base_url_with_goal, hits_with_goal) = spawn_flaky_once_sse_llm().await;
    let kernel = fast_retry_kernel();
    seed_provider_and_model(&kernel, &base_url_with_goal);

    let session = kernel
        .create_session(&NewChatDto {
            assistant_id: String::new(),
            model_id: "m-goal-retry".to_string(),
            ..NewChatDto::default()
        })
        .await
        .expect("create session");
    kernel
        .goals()
        .set_active(&session.id, "验证重试期间保留目标".to_string(), 0);

    let mut rx = kernel.subscribe_events();
    let (sid, resp) = kernel
        .send_chat(
            Some(session.id.clone()),
            &NewChatDto {
                assistant_id: String::new(),
                model_id: "m-goal-retry".to_string(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "触发一次瞬态 503 重试".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat accepted");
    assert_eq!(sid, session.id);
    assert!(!resp.queued);

    let mut retry_goal: Option<Option<Value>> = None;
    let mut saw_terminal = false;
    tokio::time::timeout(Duration::from_secs(5), async {
        while !(retry_goal.is_some() && saw_terminal) {
            match rx.recv().await {
                Ok(ServerEvent::LiveState {
                    session_id,
                    running,
                    live: Some(view),
                    goal,
                }) if session_id == sid && view.retry.is_some() && retry_goal.is_none() => {
                    assert!(running, "重试期间 LiveState.running 必须为 true");
                    retry_goal = Some(goal);
                    // 观察到首条重试 LiveState 后立即标记目标完成，避免本轮完成后再自动拉起第 2 轮
                    let _ = kernel.goals().complete(&sid);
                }
                Ok(ServerEvent::Terminal {
                    session_id,
                    kind,
                    ..
                }) if session_id == sid => {
                    assert_eq!(kind, "COMPLETED");
                    saw_terminal = true;
                }
                Ok(_) => {}
                Err(e) => panic!("event bus error: {e}"),
            }
        }
    })
    .await
    .expect("expected retry LiveState and COMPLETED terminal");

    assert!(
        hits_with_goal.load(Ordering::SeqCst) >= 2,
        "mock LLM must have been called at least twice (initial 503 + retry 200)"
    );
    let captured_goal = retry_goal
        .flatten()
        .expect("重试 LiveState 绝不可发 goal: None 抹除当前活跃目标");
    assert_eq!(captured_goal["text"], "验证重试期间保留目标");
    assert_eq!(captured_goal["status"], "ACTIVE");
    assert_eq!(captured_goal["turnCount"], 0);
    assert_eq!(captured_goal["maxTurns"], 0);

    // 2. 反例：无目标会话触发重试时，LiveState.goal 必须为 None，且序列化 JSON 省略 "goal" 字段
    let (base_url_no_goal, hits_no_goal) = spawn_flaky_once_sse_llm().await;
    let kernel2 = fast_retry_kernel();
    seed_provider_and_model(&kernel2, &base_url_no_goal);

    let mut rx2 = kernel2.subscribe_events();
    let (sid2, _) = kernel2
        .send_chat(
            None,
            &NewChatDto {
                assistant_id: String::new(),
                model_id: "m-goal-retry".to_string(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "无目标会话重试测试".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat no goal");

    let mut saw_retry_no_goal = false;
    let mut saw_terminal2 = false;
    tokio::time::timeout(Duration::from_secs(5), async {
        while !(saw_retry_no_goal && saw_terminal2) {
            match rx2.recv().await {
                Ok(ev @ ServerEvent::LiveState { .. }) => {
                    if let ServerEvent::LiveState {
                        ref session_id,
                        live: Some(ref view),
                        ref goal,
                        ..
                    } = ev
                    {
                        if session_id == &sid2 && view.retry.is_some() {
                            assert!(goal.is_none(), "无目标会话重试不得伪造 goal");
                            let serialized = serde_json::to_value(&ev).expect("serialize LiveState");
                            assert!(
                                !serialized.as_object().unwrap().contains_key("goal"),
                                "goal: None 必须由 skip_serializing_if 省略，实际：{serialized}"
                            );
                            saw_retry_no_goal = true;
                        }
                    }
                }
                Ok(ServerEvent::Terminal {
                    session_id,
                    kind,
                    ..
                }) if session_id == sid2 => {
                    assert_eq!(kind, "COMPLETED");
                    saw_terminal2 = true;
                }
                Ok(_) => {}
                Err(e) => panic!("event bus error: {e}"),
            }
        }
    })
    .await
    .expect("expected no-goal retry LiveState and COMPLETED terminal");

    assert!(hits_no_goal.load(Ordering::SeqCst) >= 2);
}
