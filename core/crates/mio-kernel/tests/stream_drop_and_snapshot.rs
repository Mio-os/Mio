use async_trait::async_trait;
use mio_agent::{AgentHook, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    message_source, ChatMessagePart, ChatRole, ModelInfo, NewChatDto, Provider, ProviderType,
    ServerEvent,
};
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::Notify;

const MODE_DROP_MID_STREAM: u8 = 0;
const MODE_OK: u8 = 1;
const MODE_HOLD_STREAMING: u8 = 2;

struct TurnAfterBarrierHook {
    entered: Arc<Notify>,
    release: Arc<Notify>,
}

#[async_trait]
impl AgentHook for TurnAfterBarrierHook {
    fn id(&self) -> &str {
        "test-turn-after-barrier"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        if let HookEvent::TurnAfter { state, .. } = event {
            if state == "FAILED" {
                self.entered.notify_waiters();
                self.release.notified().await;
            }
        }
        HookVerdict::Allow
    }
}

async fn spawn_mock_sse_llm(mode: Arc<AtomicU8>, hold_release: Arc<Notify>) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind mock llm");
    let addr = listener.local_addr().expect("local addr");
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let mode = mode.clone();
            let hold_release = hold_release.clone();
            tokio::spawn(async move {
                // Drain HTTP request headers/body briefly so reqwest finishes sending cleanly.
                let mut buf = [0u8; 4096];
                let _ = tokio::time::timeout(Duration::from_millis(200), stream.read(&mut buf)).await;
                let cur = mode.load(Ordering::SeqCst);
                let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n";
                if stream.write_all(head.as_bytes()).await.is_err() {
                    return;
                }
                match cur {
                    MODE_DROP_MID_STREAM => {
                        let chunk = "data: {\"id\":\"cmpl-1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"已收到测试消息：Te\"},\"finish_reason\":null}]}\n\n";
                        let _ = stream.write_all(chunk.as_bytes()).await;
                        let _ = stream.flush().await;
                        // Intentionally drop TCP stream mid-response without finish_reason or [DONE].
                    }
                    MODE_OK => {
                        let c1 = "data: {\"id\":\"cmpl-2\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"第二轮回复完成\"},\"finish_reason\":null}]}\n\n";
                        let c2 = "data: {\"id\":\"cmpl-2\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                        let _ = stream.write_all(c1.as_bytes()).await;
                        let _ = stream.write_all(c2.as_bytes()).await;
                        let _ = stream.flush().await;
                    }
                    MODE_HOLD_STREAMING => {
                        let chunk = "data: {\"id\":\"cmpl-3\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"正在流式输出\"},\"finish_reason\":null}]}\n\n";
                        let _ = stream.write_all(chunk.as_bytes()).await;
                        let _ = stream.flush().await;
                        let _ = tokio::time::timeout(Duration::from_secs(5), hold_release.notified()).await;
                    }
                    _ => {}
                }
            });
        }
    });
    format!("http://{addr}/v1")
}

fn seed_provider_and_model(kernel: &AgentKernel, base_url: &str) {
    let provider = Provider {
        id: "p-mock".to_string(),
        name: "Mock OpenAI".to_string(),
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
        "id": "m-mock",
        "wireId": "mio-mock-chat",
        "name": "Mio Mock Chat",
        "providerId": "p-mock",
        "type": "CHAT"
    }))
    .expect("valid model json");
    kernel.db().upsert_provider(&provider).expect("upsert provider");
    kernel.db().upsert_model(&model).expect("upsert model");
}

#[tokio::test]
async fn snapshot_reports_not_running_immediately_after_drop_mid_stream_even_while_post_turn_hook_awaits() {
    let mode = Arc::new(AtomicU8::new(MODE_DROP_MID_STREAM));
    let hold_release = Arc::new(Notify::new());
    let base_url = spawn_mock_sse_llm(mode.clone(), hold_release).await;

    let kernel = AgentKernel::new(MioDb::open_in_memory().expect("in-memory db"));
    seed_provider_and_model(&kernel, &base_url);

    let hook_entered = Arc::new(Notify::new());
    let hook_release = Arc::new(Notify::new());
    kernel.hooks().register(Arc::new(TurnAfterBarrierHook {
        entered: hook_entered.clone(),
        release: hook_release.clone(),
    }));

    let mut rx = kernel.subscribe_events();
    let (session_id, reply) = kernel
        .send_chat(
            None,
            &NewChatDto {
                assistant_id: String::new(),
                model_id: "m-mock".to_string(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "Test drop_mid_stream fault".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat accepted");
    assert!(!reply.queued);

    let mut saw_display_failed = false;
    let mut saw_terminal_failed = false;
    tokio::time::timeout(Duration::from_secs(5), async {
        while !(saw_display_failed && saw_terminal_failed) {
            match rx.recv().await {
                Ok(ServerEvent::DisplayFailed {
                    session_id: sid,
                    message,
                    ..
                }) if sid == session_id => {
                    assert!(
                        message.contains("连接提前断开，未收到生成结束标记"),
                        "unexpected display_failed message: {message}"
                    );
                    saw_display_failed = true;
                }
                Ok(ServerEvent::Terminal {
                    session_id: sid,
                    kind,
                    ..
                }) if sid == session_id => {
                    assert_eq!(kind, "FAILED");
                    saw_terminal_failed = true;
                }
                Ok(_) => {}
                Err(e) => panic!("event bus error: {e}"),
            }
        }
    })
    .await
    .expect("expected DisplayFailed + Terminal(FAILED)");

    // Ensure runner.execute is actively blocked inside TurnAfter hook (active_run is STILL Some,
    // RunFinished has NOT reached SessionActor yet) — Snapshot MUST already report running = false.
    tokio::time::timeout(Duration::from_secs(3), hook_entered.notified())
        .await
        .expect("TurnAfter hook should be reached after Terminal");

    let snap = kernel.snapshot(&session_id).await;
    assert!(
        !snap.running,
        "Snapshot 必须在 clear_live_reply() 后立即报 running=false，绝不可因后置钩子未发 RunFinished 而回滚成 running=true"
    );
    assert!(snap.live.is_none());
    assert!(snap.live_reply_id.is_none());

    // Verify persisted partial reply exists with interrupted=true without needing reload/recovery.
    let tl = kernel.db().get_timeline(&session_id).expect("timeline");
    let assistant = tl
        .messages
        .iter()
        .find(|m| m.role == ChatRole::Assistant)
        .expect("partial assistant reply persisted");
    assert_eq!(
        assistant
            .stats
            .as_ref()
            .and_then(|s| s.get("interrupted"))
            .and_then(|v| v.as_bool()),
        Some(true)
    );

    // Release TurnAfter hook so RunFinished completes, then verify second turn on SAME session succeeds.
    hook_release.notify_waiters();
    for _ in 0..50 {
        if !kernel.is_session_running(&session_id).await {
            break;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    assert!(!kernel.is_session_running(&session_id).await);

    mode.store(MODE_OK, Ordering::SeqCst);
    let (_, second_reply) = kernel
        .send_chat(
            Some(session_id.clone()),
            &NewChatDto::default(),
            vec![ChatMessagePart::Text {
                content: "Second turn after fault reset".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("second turn accepted");
    assert!(!second_reply.queued);

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            if let Ok(ServerEvent::Terminal {
                session_id: sid,
                run_id,
                kind,
                ..
            }) = rx.recv().await
            {
                if sid == session_id && run_id == second_reply.run_id {
                    assert_eq!(kind, "COMPLETED");
                    break;
                }
            }
        }
    })
    .await
    .expect("second turn should complete normally");

    let snap_after = kernel.snapshot(&session_id).await;
    assert!(!snap_after.running);
}

#[tokio::test]
async fn snapshot_reports_running_true_during_active_stream_and_stop_returns_none_when_idle() {
    let mode = Arc::new(AtomicU8::new(MODE_HOLD_STREAMING));
    let hold_release = Arc::new(Notify::new());
    let base_url = spawn_mock_sse_llm(mode, hold_release.clone()).await;

    let kernel = AgentKernel::new(MioDb::open_in_memory().expect("in-memory db"));
    seed_provider_and_model(&kernel, &base_url);

    let mut rx = kernel.subscribe_events();
    let (session_id, _) = kernel
        .send_chat(
            None,
            &NewChatDto {
                assistant_id: String::new(),
                model_id: "m-mock".to_string(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "Hold streaming".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat accepted");

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            if let Ok(ServerEvent::DisplayPartsDelta {
                session_id: sid, ..
            }) = rx.recv().await
            {
                if sid == session_id {
                    break;
                }
            }
        }
    })
    .await
    .expect("expected active streaming delta");

    let live_snap = kernel.snapshot(&session_id).await;
    assert!(live_snap.running, "活跃流式期间 Snapshot 必须报 running=true");
    assert!(live_snap.live_reply_id.is_some());

    let stopped = kernel.stop_session(&session_id).await;
    assert!(stopped.is_some(), "活跃流式期间 stop_session 必须命中并返回 run_id");
    hold_release.notify_waiters();

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            if let Ok(ServerEvent::Terminal {
                session_id: sid,
                kind,
                ..
            }) = rx.recv().await
            {
                if sid == session_id {
                    assert_eq!(kind, "CANCELLED");
                    break;
                }
            }
        }
    })
    .await
    .expect("expected Terminal(CANCELLED)");

    for _ in 0..50 {
        if !kernel.is_session_running(&session_id).await {
            break;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    assert!(!kernel.snapshot(&session_id).await.running);
    assert!(
        kernel.stop_session(&session_id).await.is_none(),
        "空闲会话再调 stop_session 必须返回 None（供 HTTP 层返回 ok=false）"
    );
}
