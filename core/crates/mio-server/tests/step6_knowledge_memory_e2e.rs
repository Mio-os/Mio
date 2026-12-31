use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use base64::Engine;
use http_body_util::BodyExt;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::ServerEvent;
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::net::TcpListener;
use tower::ServiceExt;

#[tokio::test]
async fn end_to_end_rag_memory_macros_and_jsonl_prompt_snapshot() {
    let step_counter = Arc::new(AtomicUsize::new(0));
    let step_clone = step_counter.clone();
    let captured_step0 = Arc::new(std::sync::Mutex::new(Option::<serde_json::Value>::None));
    let cap0_clone = captured_step0.clone();
    let captured_tool_msg = Arc::new(std::sync::Mutex::new(String::new()));
    let cap_tool_clone = captured_tool_msg.clone();

    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<serde_json::Value>| {
            let counter = step_clone.clone();
            let cap0 = cap0_clone.clone();
            let cap_tool = cap_tool_clone.clone();
            async move {
                let step = counter.fetch_add(1, Ordering::SeqCst);
                let sse = if step == 0 {
                    *cap0.lock().unwrap() = Some(payload);
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_kb\",\"type\":\"function\",\"function\":{\"name\":\"knowledge_search\",\"arguments\":\"{\\\"kb_id\\\":\\\"kb-rust\\\",\\\"query\\\":\\\"Actor 模型\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                } else {
                    if let Some(msgs) = payload["messages"].as_array() {
                        for m in msgs {
                            if m["role"] == "tool" {
                                if let Some(c) = m["content"].as_str() {
                                    *cap_tool.lock().unwrap() = c.to_string();
                                }
                            }
                        }
                    }
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"根据知识库，Mio 采用每会话 Tokio Actor 模型。\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                };
                axum::response::Response::builder()
                    .status(StatusCode::OK)
                    .header(CONTENT_TYPE, "text/event-stream")
                    .body(Body::from(sse))
                    .unwrap()
            }
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let llm_addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, mock_llm).await.unwrap();
    });

    let tmp_dir = std::env::temp_dir().join(format!("mio_step6_e2e_{}", uuid::Uuid::new_v4()));
    let bus = ServerEventBus::new();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), tmp_dir.clone());
    let state = Arc::new(AppState {
        node_id: "node-s6".to_string(),
        node_name: "Step6 Node".to_string(),
        auth: ServerAuth::new("tok-s6"),
        kernel,
        event_bus: bus.clone(),
    });
    let app = build_router(state);

    // 1. 注册 Provider、Model、带 {{profile_global}} 的 Preset 与 Config
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-s6")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"id":"p-s6","name":"MockS6","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-s6"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/models")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"m-s6","wireId":"gpt-s6","name":"GPT S6","providerId":"p-s6","type":"CHAT"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/presets/preset-s6")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"preset-s6","name":"MemPreset","squashSystemMessages":true,"entries":[{"entryIndex":0,"identifier":"main","name":"Main","enabled":true,"role":"system","content":"Profile={{profile_global}}","systemPrompt":true,"marker":false,"mounted":true},{"entryIndex":1,"identifier":"chatHistory","name":"History","enabled":true,"role":"system","content":"","systemPrompt":true,"marker":true,"mounted":true}]}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"presetId":"preset-s6"}"#))
                .unwrap(),
        )
        .await
        .unwrap();

    // 2. 写入并置顶一条 GLOBAL PROFILE 记忆
    let write_mem = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/memory/write")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"scope":{"type":"GLOBAL","id":""},"category":"PROFILE","name":"prefs","content":"用户偏好 Rust 极致性能。"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(write_mem.status(), StatusCode::OK);

    let pin_mem = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/memory/pin")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"scope":{"type":"GLOBAL","id":""},"category":"PROFILE","name":"prefs","pinned":true}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(pin_mem.status(), StatusCode::OK);

    // 3. 创建知识库并上传一篇文档（Base64）
    let put_kb = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/knowledge/bases/kb-rust")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"id":"kb-rust","name":"Mio Arch","topK":3}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(put_kb.status(), StatusCode::OK);

    let doc_b64 = base64::engine::general_purpose::STANDARD
        .encode("Mio Rust 核心采用每会话独立 Tokio Actor 模型，彻底摆脱全局大锁。");
    let up_doc = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/knowledge/bases/kb-rust/documents")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"fileName":"actor.md","mime":"text/markdown","base64":"{doc_b64}"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(up_doc.status(), StatusCode::CREATED);

    // 4. 开启知识库检索工具组并发消息，触发 {{profile_global}} 注入 + search_knowledge 只读工具（GUARDED 自动放行）+ JSONL 快照落盘
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"presetId":"preset-s6","localTools":["knowledge_search"]}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let mut rx = bus.subscribe(None).2;
    let send_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-s6")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-s6"},"parts":[{"type":"text","content":"查一下 Actor 模型"}],"requestId":"req-s6"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    let send_json: serde_json::Value =
        serde_json::from_slice(&send_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let session_id = send_json["sessionId"].as_str().unwrap().to_string();

    tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let env = rx.recv().await.unwrap();
            if let ServerEvent::Terminal {
                session_id: s,
                kind,
                ..
            } = env.event
            {
                if s == session_id {
                    assert_eq!(kind, "COMPLETED");
                    break;
                }
            }
        }
    })
    .await
    .expect("expected Step 6 turn completion");

    // 校验 Step 0 发出的系统提示词包含常驻记忆
    let step0_body = captured_step0.lock().unwrap().clone().unwrap();
    let sys_text = step0_body["messages"][0]["content"].as_str().unwrap();
    assert!(
        sys_text.contains("用户偏好 Rust 极致性能"),
        "expected pinned memory macro in system prompt, got: {sys_text}"
    );

    // 校验 search_knowledge 命中文档内容回流到了 Step 1
    let tool_out = captured_tool_msg.lock().unwrap().clone();
    assert!(
        tool_out.contains("Tokio Actor 模型"),
        "expected RAG hit in tool output, got: {tool_out}"
    );

    // 等待异步 JSONL 与 Prompt 快照写盘完成后校验 REST 读取接口
    tokio::time::sleep(Duration::from_millis(80)).await;
    let trace_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/session-logs/{session_id}"))
                .header(AUTHORIZATION, "Bearer tok-s6")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let trace_json: serde_json::Value =
        serde_json::from_slice(&trace_resp.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    let events = trace_json.as_array().unwrap();
    let assembled = events
        .iter()
        .find(|e| e["type"] == "prompt/assembled")
        .expect("expected prompt/assembled trace event");
    let snap_hash = assembled["payload"]["snapshotHash"].as_str().unwrap();

    let snap_resp = app
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/session-logs/snapshots/{snap_hash}"))
                .header(AUTHORIZATION, "Bearer tok-s6")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(snap_resp.status(), StatusCode::OK);
    let snap_json: serde_json::Value =
        serde_json::from_slice(&snap_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert!(snap_json["value"]
        .as_str()
        .unwrap()
        .contains("查一下 Actor 模型"));

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
