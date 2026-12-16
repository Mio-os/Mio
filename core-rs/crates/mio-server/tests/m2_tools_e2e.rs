use axum::body::Body;
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
use axum::http::{Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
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

fn test_app_with_data_dir(data_dir: std::path::PathBuf) -> (Router, ServerEventBus, AgentKernel) {
    let bus = ServerEventBus::new();
    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir);
    let state = Arc::new(AppState {
        node_id: "node-m2-test".to_string(),
        node_name: "M2 Test Node".to_string(),
        auth: ServerAuth::new("tok-m2"),
        kernel: kernel.clone(),
        event_bus: bus.clone(),
    });
    (build_router(state), bus, kernel)
}

async fn setup_provider_and_model(app: &Router, llm_addr: std::net::SocketAddr) {
    let put_prov = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/providers/p-m2")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"id":"p-m2","name":"MockM2","type":"OpenAI","baseUrl":"http://{llm_addr}","apiKey":"sk-m2"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(put_prov.status(), StatusCode::OK);

    let add_model = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/models")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"id":"m-m2","wireId":"gpt-m2","name":"GPT M2","providerId":"p-m2","type":"CHAT"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(add_model.status(), StatusCode::OK);
}

#[tokio::test]
async fn end_to_end_multi_step_tool_loop_writes_reads_and_updates_todos() {
    let step_counter = Arc::new(AtomicUsize::new(0));
    let step_clone = step_counter.clone();
    let captured_step2 = Arc::new(std::sync::Mutex::new(Option::<serde_json::Value>::None));
    let cap2_clone = captured_step2.clone();

    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<serde_json::Value>| {
            let counter = step_clone.clone();
            let cap2 = cap2_clone.clone();
            async move {
                let step = counter.fetch_add(1, Ordering::SeqCst);
                let sse = match step {
                    0 => concat!(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_w\",\"type\":\"function\",\"function\":{\"name\":\"workenv_write_file\",\"arguments\":\"{\\\"path\\\":\\\"notes/m2.txt\\\",\\\"content\\\":\\\"Hello from Mio M2\\\"}\"}}]},\"finish_reason\":null}]}\n\n",
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"id\":\"call_todo\",\"type\":\"function\",\"function\":{\"name\":\"todo_write\",\"arguments\":\"{\\\"items\\\":[{\\\"text\\\":\\\"Verify M2 tool loop\\\",\\\"status\\\":\\\"completed\\\",\\\"priority\\\":\\\"high\\\"}]}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                        "data: [DONE]\n\n"
                    ),
                    1 => {
                        *cap2.lock().unwrap() = Some(payload);
                        concat!(
                            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_r\",\"type\":\"function\",\"function\":{\"name\":\"workenv_read_file\",\"arguments\":\"{\\\"path\\\":\\\"notes/m2.txt\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                            "data: [DONE]\n\n"
                        )
                    }
                    _ => concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"文件写入并读取完成：Hello from Mio M2\"},\"finish_reason\":\"stop\"}]}\n\n",
                        "data: [DONE]\n\n"
                    ),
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

    let tmp_dir = std::env::temp_dir().join(format!("mio_m2_e2e_{}", uuid::Uuid::new_v4()));
    let (app, bus, kernel) = test_app_with_data_dir(tmp_dir.clone());
    setup_provider_and_model(&app, llm_addr).await;
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"localTools":["workenv_write_file","workenv_read_file","todo_write"]}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();

    // 1. 创建会话并通过两步二次确认升至 FULL 模式
    let new_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/new")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"assistantId":"","modelId":"m-m2"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(new_resp.status(), StatusCode::CREATED);
    let created: serde_json::Value =
        serde_json::from_slice(&new_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let session_id = created["id"].as_str().unwrap().to_string();

    let req_full = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri(format!("/api/v1/sessions/{session_id}/permission"))
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"mode":"FULL"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    let perm1: serde_json::Value =
        serde_json::from_slice(&req_full.into_body().collect().await.unwrap().to_bytes()).unwrap();
    assert_eq!(perm1["mode"], "GUARDED");
    let cid = perm1["challengeId"].as_str().unwrap().to_string();

    let confirm_full = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri(format!("/api/v1/sessions/{session_id}/permission/confirm"))
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(r#"{{"challengeId":"{cid}"}}"#)))
                .unwrap(),
        )
        .await
        .unwrap();
    let perm2: serde_json::Value =
        serde_json::from_slice(&confirm_full.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(perm2["mode"], "FULL");

    let mut rx = bus.subscribe(None).2;

    // 2. 发送触发 3 步工具闭环
    let send_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"sessionId":"{session_id}","newChat":{{"assistantId":"","modelId":"m-m2"}},"parts":[{{"type":"text","content":"请写一个笔记并读回"}}],"requestId":"req-m2-1"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(send_resp.status(), StatusCode::OK);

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
    .expect("timed out waiting for multi-step tool loop");

    // 3. 验证真实磁盘文件、Todo 清单以及多步执行次数
    let written = std::fs::read_to_string(kernel.workspaces().default_dir().join("notes/m2.txt"))
        .expect("file should exist on disk");
    assert_eq!(written, "Hello from Mio M2");
    assert_eq!(step_counter.load(Ordering::SeqCst), 3);
    assert!(captured_step2.lock().unwrap().is_some());

    let todos_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .uri(format!("/api/v1/sessions/{session_id}/todos"))
                .header(AUTHORIZATION, "Bearer tok-m2")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    let todos: serde_json::Value =
        serde_json::from_slice(&todos_resp.into_body().collect().await.unwrap().to_bytes())
            .unwrap();
    assert_eq!(todos.as_array().unwrap().len(), 1);
    assert_eq!(todos[0]["text"], "Verify M2 tool loop");

    let _ = std::fs::remove_dir_all(&tmp_dir);
}

#[tokio::test]
async fn end_to_end_guarded_approval_gate_pauses_then_runs_shell() {
    let step_counter = Arc::new(AtomicUsize::new(0));
    let step_clone = step_counter.clone();
    let captured_tool_output = Arc::new(std::sync::Mutex::new(String::new()));
    let cap_clone = captured_tool_output.clone();

    let mock_llm = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<serde_json::Value>| {
            let counter = step_clone.clone();
            let cap = cap_clone.clone();
            async move {
                let step = counter.fetch_add(1, Ordering::SeqCst);
                let sse = if step == 0 {
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_sh\",\"type\":\"function\",\"function\":{\"name\":\"workenv_shell\",\"arguments\":\"{\\\"command\\\":\\\"echo hello_mio_m2\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                        "data: [DONE]\n\n"
                    )
                } else {
                    if let Some(msgs) = payload["messages"].as_array() {
                        for m in msgs {
                            if m["role"] == "tool" {
                                if let Some(c) = m["content"].as_str() {
                                    *cap.lock().unwrap() = c.to_string();
                                }
                            }
                        }
                    }
                    concat!(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Shell 已执行完成\"},\"finish_reason\":\"stop\"}]}\n\n",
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

    let tmp_dir = std::env::temp_dir().join(format!("mio_m2_guard_{}", uuid::Uuid::new_v4()));
    let (app, bus, _kernel) = test_app_with_data_dir(tmp_dir.clone());
    setup_provider_and_model(&app, llm_addr).await;
    let _ = app
        .clone()
        .oneshot(
            Request::builder()
                .method("PUT")
                .uri("/api/v1/config")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(r#"{"localTools":["workenv_shell"]}"#))
                .unwrap(),
        )
        .await
        .unwrap();

    let mut rx = bus.subscribe(None).2;

    // 默认就是 GUARDED 模式：发送请求触发 workenv_shell，必然挂起等待人工审批
    let send_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/send")
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(
                    r#"{"sessionId":null,"newChat":{"assistantId":"","modelId":"m-m2"},"parts":[{"type":"text","content":"执行 echo"}],"requestId":"req-m2-guard"}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(send_resp.status(), StatusCode::OK);
    let send_json: serde_json::Value =
        serde_json::from_slice(&send_resp.into_body().collect().await.unwrap().to_bytes()).unwrap();
    let session_id = send_json["sessionId"].as_str().unwrap().to_string();

    // 1. 等待 InteractionsSnapshot 事件推送出待审批工单
    let approval_id = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let env = rx.recv().await.unwrap();
            if let ServerEvent::InteractionsSnapshot {
                session_id: s,
                approvals,
                ..
            } = env.event
            {
                if s == session_id && !approvals.is_empty() {
                    assert_eq!(approvals[0].tool_name, "workenv_shell");
                    break approvals[0].id.clone();
                }
            }
        }
    })
    .await
    .expect("expected pending tool approval in GUARDED mode");

    // 2. 通过 REST 审批接口点击“放行”
    let approve_resp = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri(format!("/api/v1/approvals/{approval_id}"))
                .header(AUTHORIZATION, "Bearer tok-m2")
                .header(CONTENT_TYPE, "application/json")
                .body(Body::from(format!(
                    r#"{{"sessionId":"{session_id}","allow":true,"rememberPattern":"shell:echo"}}"#
                )))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(approve_resp.status(), StatusCode::OK);

    // 3. 等待整轮完成后校验真实 Shell 输出回流到了 Step 2
    tokio::time::timeout(Duration::from_secs(8), async {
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
    .expect("timed out waiting for shell tool turn completion");

    let out = captured_tool_output.lock().unwrap().clone();
    assert!(
        out.contains("hello_mio_m2"),
        "expected shell stdout in Step 2 tool message, got: {out}"
    );

    let _ = std::fs::remove_dir_all(&tmp_dir);
}
