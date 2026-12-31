use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{
    message_source, ChatMessagePart, ChatRole, ModelInfo, NewChatDto, Provider, ProviderType,
    ServerEvent,
};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::Notify;

async fn spawn_slow_then_fast_mock_llm(
    first_req_entered: Arc<Notify>,
    first_req_release: Arc<Notify>,
) -> (String, Arc<AtomicUsize>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind mock llm");
    let addr = listener.local_addr().expect("local addr");
    let req_count = Arc::new(AtomicUsize::new(0));
    let req_count_srv = req_count.clone();

    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let n = req_count_srv.fetch_add(1, Ordering::SeqCst) + 1;
            let entered = first_req_entered.clone();
            let release = first_req_release.clone();
            tokio::spawn(async move {
                let mut buf = [0u8; 8192];
                let _ = tokio::time::timeout(Duration::from_millis(200), stream.read(&mut buf)).await;
                let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n";
                if stream.write_all(head.as_bytes()).await.is_err() {
                    return;
                }
                if n == 1 {
                    let c1 = "data: {\"id\":\"cmpl-1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"第一条慢消息回复中\"},\"finish_reason\":null}]}\n\n";
                    let _ = stream.write_all(c1.as_bytes()).await;
                    let _ = stream.flush().await;
                    entered.notify_waiters();
                    let _ = tokio::time::timeout(Duration::from_secs(5), release.notified()).await;
                    let c2 = "data: {\"id\":\"cmpl-1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"（完成）\"},\"finish_reason\":null}]}\n\n";
                    let c3 = "data: {\"id\":\"cmpl-1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                    let _ = stream.write_all(c2.as_bytes()).await;
                    let _ = stream.write_all(c3.as_bytes()).await;
                    let _ = stream.flush().await;
                } else {
                    let c1 = "data: {\"id\":\"cmpl-2\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"[Mio-Mock 回复] 已收到测试消息：排队插话消息\"},\"finish_reason\":null}]}\n\n";
                    let c2 = "data: {\"id\":\"cmpl-2\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
                    let _ = stream.write_all(c1.as_bytes()).await;
                    let _ = stream.write_all(c2.as_bytes()).await;
                    let _ = stream.flush().await;
                }
            });
        }
    });

    (format!("http://{addr}/v1"), req_count)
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
async fn steer_consumption_emits_empty_pending_queue_sse_before_turn_completion() {
    let entered = Arc::new(Notify::new());
    let release = Arc::new(Notify::new());
    let (base_url, req_count) = spawn_slow_then_fast_mock_llm(entered.clone(), release.clone()).await;

    let kernel = AgentKernel::new(MioDb::open_in_memory().expect("in-memory db"));
    seed_provider_and_model(&kernel, &base_url);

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
                content: "第一条慢消息".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("send_chat accepted");
    assert!(!reply.queued);

    // 等第 1 步流式请求真正开始
    tokio::time::timeout(Duration::from_secs(5), entered.notified())
        .await
        .expect("first LLM request should start");

    // 运行期间投递立即插话（Steer）
    let ok = kernel
        .enqueue_steer(
            &session_id,
            vec![ChatMessagePart::Text {
                content: "排队插话消息".to_string(),
            }],
            message_source::USER,
        )
        .await;
    assert!(ok, "运行中投递 steer 必须成功");
    assert_eq!(kernel.pending(&session_id).await.len(), 1);

    // 放行第 1 步，驱动 AgentLoop 步边界注入 steer → confirm_steers → 跑第 2 步并收口
    release.notify_waiters();

    let mut pending_snapshots: Vec<Vec<String>> = Vec::new();
    let mut saw_empty_before_terminal = false;
    let mut saw_terminal_completed = false;

    tokio::time::timeout(Duration::from_secs(5), async {
        while !saw_terminal_completed {
            match rx.recv().await {
                Ok(ServerEvent::PendingQueueState {
                    session_id: sid,
                    items,
                }) if sid == session_id => {
                    let previews: Vec<String> = items.into_iter().map(|i| i.preview).collect();
                    if previews.is_empty() && !saw_terminal_completed {
                        saw_empty_before_terminal = true;
                    }
                    pending_snapshots.push(previews);
                }
                Ok(ServerEvent::Terminal {
                    session_id: sid,
                    kind,
                    ..
                }) if sid == session_id => {
                    assert_eq!(kind, "COMPLETED");
                    saw_terminal_completed = true;
                }
                Ok(_) => {}
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {}
                Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
            }
        }
    })
    .await
    .expect("turn should complete cleanly");

    assert_eq!(req_count.load(Ordering::SeqCst), 2, "应完成 2 次 LLM 请求（首问 + 插话）");
    assert_eq!(
        pending_snapshots,
        vec![vec!["排队插话消息".to_string()], Vec::<String>::new()],
        "必须先广播含 1 条 steer 的 pending_queue，再在 confirm_steers 时精确广播空列表 []"
    );
    assert!(
        saw_empty_before_terminal,
        "pending_queue([]) 必须在 Terminal(COMPLETED) 之前实时广播"
    );
    assert!(
        kernel.pending(&session_id).await.is_empty(),
        "GET /pending 在消费后必须返回 []"
    );

    let timeline = kernel.db().get_timeline(&session_id).expect("timeline");
    let user_texts: Vec<String> = timeline
        .messages
        .iter()
        .filter(|m| m.role == ChatRole::User)
        .flat_map(|m| m.parts.iter())
        .filter_map(|p| match p {
            ChatMessagePart::Text { content } => Some(content.clone()),
            _ => None,
        })
        .collect();
    assert_eq!(
        user_texts,
        vec!["第一条慢消息".to_string(), "排队插话消息".to_string()]
    );
    let assistant_count = timeline
        .messages
        .iter()
        .filter(|m| m.role == ChatRole::Assistant)
        .count();
    assert_eq!(assistant_count, 2, "两条用户消息都应落库完整助手回复");
}

#[tokio::test]
async fn stop_cancelled_preserves_legitimately_queued_turn_without_false_clear() {
    let entered = Arc::new(Notify::new());
    let release = Arc::new(Notify::new());
    let (base_url, _) = spawn_slow_then_fast_mock_llm(entered.clone(), release.clone()).await;

    let kernel = AgentKernel::new(MioDb::open_in_memory().expect("in-memory db"));
    seed_provider_and_model(&kernel, &base_url);

    let mut rx = kernel.subscribe_events();
    let (session_id, first) = kernel
        .send_chat(
            None,
            &NewChatDto {
                assistant_id: String::new(),
                model_id: "m-mock".to_string(),
                ..NewChatDto::default()
            },
            vec![ChatMessagePart::Text {
                content: "运行中的首轮".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("first turn accepted");
    assert!(!first.queued);

    tokio::time::timeout(Duration::from_secs(5), entered.notified())
        .await
        .expect("first request started");

    // 再发一条作为 queued Turn 入队（区别于 Steer，本轮硬停止后仍合法留在收件箱）
    let (_, queued_reply) = kernel
        .send_chat(
            Some(session_id.clone()),
            &NewChatDto::default(),
            vec![ChatMessagePart::Text {
                content: "硬停止后保留的排队消息".to_string(),
            }],
            message_source::USER,
        )
        .await
        .expect("queued turn accepted");
    assert!(queued_reply.queued);

    // 用户点击停止（POST /stop → CANCELLED）
    let stopped = kernel.stop_session(&session_id).await;
    assert!(stopped.is_some());
    release.notify_waiters();

    let mut saw_cancelled = false;
    let mut saw_empty_pending = false;
    tokio::time::timeout(Duration::from_secs(5), async {
        while !saw_cancelled {
            match rx.recv().await {
                Ok(ServerEvent::PendingQueueState {
                    session_id: sid,
                    items,
                }) if sid == session_id && items.is_empty() => {
                    saw_empty_pending = true;
                }
                Ok(ServerEvent::Terminal {
                    session_id: sid,
                    kind,
                    ..
                }) if sid == session_id => {
                    assert_eq!(kind, "CANCELLED");
                    saw_cancelled = true;
                }
                Ok(_) => {}
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {}
                Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
            }
        }
    })
    .await
    .expect("cancelled terminal expected");

    assert!(
        !saw_empty_pending,
        "硬停止取消当前回合不得误清空合法排队 Turn 或广播假空队列"
    );
    let remaining = kernel.pending(&session_id).await;
    assert_eq!(remaining.len(), 1);
    assert_eq!(remaining[0].kind, "TURN");
    assert_eq!(remaining[0].preview, "硬停止后保留的排队消息");

    // 手动删除该排队项后，应立刻广播 pending_queue([])
    assert!(kernel.remove_pending(&session_id, &remaining[0].id).await);
    assert!(kernel.pending(&session_id).await.is_empty());
    let drained = tokio::time::timeout(Duration::from_secs(2), async {
        loop {
            if let Ok(ServerEvent::PendingQueueState {
                session_id: sid,
                items,
            }) = rx.recv().await
            {
                if sid == session_id && items.is_empty() {
                    return true;
                }
            }
        }
    })
    .await
    .unwrap_or(false);
    assert!(drained, "手动撤回最后一条排队项必须广播空 pending_queue");
}
