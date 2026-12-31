//! 第二批端到端验证：
//! 1. `POST /api/v1/sessions/{id}/compress` 走 `CompressionPlanner` + 真 LLM 摘要，精确插队在折叠边界（保留尾部消息）；
//! 2. 压缩后再发新消息时，Prompt 只送「摘要 + 保留尾段」，不再重复送已折叠历史；
//! 3. `capabilityConfig.chatVideoInput` 驱动 OpenAI `video_url` Base64 内联块。

use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::ChatMessagePart;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tower::ServiceExt;
use uuid::Uuid;

async fn spawn_batch2_mock_llm() -> (String, Arc<Mutex<Vec<Value>>>) {
    let captured = Arc::new(Mutex::new(Vec::<Value>::new()));
    let cap_clone = captured.clone();
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(body): Json<Value>| {
            let cap = cap_clone.clone();
            async move {
                let is_compress = body["messages"]
                    .as_array()
                    .and_then(|arr| arr.first())
                    .and_then(|m| m["content"].as_str())
                    .is_some_and(|s| s.contains("对话历史压缩器"));
                cap.lock().unwrap().push(body);
                let reply = if is_compress {
                    "LLM真实压缩摘要：历史已确认架构选型A并完成第一阶段验证。"
                } else {
                    "收到，继续推进下一步。"
                };
                let sse = format!(
                    "data: {{\"choices\":[{{\"delta\":{{\"content\":\"{reply}\"}},\"finish_reason\":null}}]}}\n\n\
                     data: {{\"choices\":[{{\"delta\":{{}},\"finish_reason\":\"stop\"}}],\"usage\":{{\"prompt_tokens\":30,\"completion_tokens\":10}}}}\n\n\
                     data: [DONE]\n\n"
                );
                axum::response::Response::builder()
                    .status(200)
                    .header("content-type", "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1"), captured)
}

async fn api_json(
    app: &Router,
    method: Method,
    uri: &str,
    body: Option<Value>,
) -> (StatusCode, Value) {
    let req_body = match body {
        Some(v) => Body::from(v.to_string()),
        None => Body::empty(),
    };
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 2 * 1024 * 1024)
        .await
        .unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

#[tokio::test]
async fn batch2_real_llm_compression_and_openai_video_url_e2e() {
    let (mock_base, captured) = spawn_batch2_mock_llm().await;
    let db = MioDb::open_in_memory().unwrap();
    let kernel = AgentKernel::new(db.clone());
    let state = Arc::new(AppState {
        node_id: "node-b2".into(),
        node_name: "Batch2".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    let endpoint = format!("{mock_base}/chat/completions");
    let cap_cfg = json!({
        "chatVideoInput": { "endpoint": endpoint, "mode": "Enabled" }
    })
    .to_string();

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/p-b2",
        Some(json!({
            "id": "p-b2",
            "name": "MockB2",
            "type": "OpenAI",
            "baseUrl": mock_base,
            "apiKey": "sk-b2",
            "path": "/chat/completions",
            "enabled": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/m-b2",
        Some(json!({
            "id": "m-b2",
            "wireId": "mock-b2",
            "name": "Mock B2",
            "providerId": "p-b2",
            "type": "CHAT",
            "inputModalities": ["TEXT", "IMAGE"],
            "outputModalities": ["TEXT"],
            "contextTokens": 32000,
            "capabilityConfig": cap_cfg
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, sess) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({ "modelId": "m-b2" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = sess["id"].as_str().unwrap().to_string();

    // 写入足够长的 6 条对话历史（确保四门禁触发折叠且尾部保留）
    let filler = "这是用于触发真实上下文压缩的详细架构背景讨论与实验验证记录。".repeat(12);
    for round in 1..=3 {
        db.append_user(
            &sid,
            &format!("u-{round}"),
            &[ChatMessagePart::Text {
                content: format!("第{round}轮用户问题 MARKER_ROUND_{round}：{filler}"),
            }],
            "user",
        )
        .unwrap();
        db.append_assistant(
            &sid,
            &format!("a-{round}"),
            &[ChatMessagePart::Text {
                content: format!("第{round}轮助手详答 REPLY_ROUND_{round}：{filler}"),
            }],
            Some("m-b2"),
            round * 1000,
            Some(round * 1000 + 500),
        )
        .unwrap();
    }

    // 1. 手动触发压缩 → 调 Mock LLM 产出真实摘要，插在折叠边界（保留末尾消息）
    let (st, comp) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/sessions/{sid}/compress"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(comp["outcome"], "COMPRESSED", "compress resp: {comp}");
    assert!(comp["foldedCount"].as_i64().unwrap() >= 2);
    assert!(comp["freedTokens"].as_i64().unwrap() > 0);

    let chain = comp["chain"].as_array().unwrap();
    let summary_idx = chain
        .iter()
        .position(|m| {
            m["parts"]
                .as_array()
                .unwrap()
                .iter()
                .any(|p| p["type"] == "summary")
        })
        .expect("summary row must exist in chain");
    assert!(
        summary_idx < chain.len() - 1,
        "summary row must be inserted BEFORE kept tail messages, idx={summary_idx}, len={}",
        chain.len()
    );
    let summary_text = chain[summary_idx]["parts"][0]["content"].as_str().unwrap();
    assert!(summary_text.contains("LLM真实压缩摘要"));

    // 2. 准备临时 MP4 并发送新消息 → 同时验证：
    //    (a) 提示词带上了 LLM 摘要且不再重复送第 1 轮已折叠旧消息；
    //    (b) `capabilityConfig.chatVideoInput = Enabled` 将 .mp4 编成 OpenAI `video_url` 块
    let attach_dir = kernel.data_dir().join("attachments");
    std::fs::create_dir_all(&attach_dir).unwrap();
    let tmp_mp4 = attach_dir.join(format!("mio-clip-{}.mp4", Uuid::new_v4()));
    std::fs::write(&tmp_mp4, b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom").unwrap();
    let mp4_uri = format!("file:///{}", tmp_mp4.to_string_lossy().replace('\\', "/"));

    let mut ev_rx = kernel.subscribe_events();
    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [
                { "type": "text", "content": "请看这个视频并结合摘要回答" },
                { "type": "document", "url": mp4_uri, "fileName": "demo.mp4" }
            ]
        })),
    )
    .await;
    assert!(st.is_success());

    let done = tokio::time::timeout(std::time::Duration::from_secs(5), async {
        while let Ok(ev) = ev_rx.recv().await {
            if matches!(ev, mio_model::ServerEvent::Terminal { ref session_id, .. } if session_id == &sid) {
                break;
            }
        }
    })
    .await;
    let _ = std::fs::remove_file(&tmp_mp4);
    assert!(done.is_ok(), "chat turn after compress timed out");

    let caps = captured.lock().unwrap();
    assert_eq!(caps.len(), 2, "expected 1 compress call + 1 chat call");
    let chat_req = &caps[1];
    let chat_str = chat_req.to_string();
    assert!(
        chat_str.contains("LLM真实压缩摘要"),
        "post-compress prompt must include LLM summary"
    );
    assert!(
        !chat_str.contains("MARKER_ROUND_1"),
        "folded round 1 must not be re-sent in prompt window"
    );
    assert!(
        chat_str.contains("REPLY_ROUND_3"),
        "kept tail round 3 must stay in prompt window"
    );
    assert!(
        chat_str.contains("\"type\":\"video_url\"") && chat_str.contains("data:video/mp4;base64,"),
        "OpenAI request must include base64 video_url block, got: {chat_str}"
    );
}
