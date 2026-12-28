//! BUG-0014 全链路 HTTP + SSE + AgentLoop + ProcessManager 端到端测试：
//! 1. 后台短命令自然退出后，`job_output` + `job_list` + `job_cancel` 在真实回合内全部收口（`running=false`），
//!    `job_cancel` 精确返回「作业 proc_<id> 已处于 finished，无需取消。」而非「未找到后台作业」；
//! 2. 运行中长命令连调两次 `job_cancel` 后平滑落定为 `cancelled`（`exit=null`），
//!    `GET /api/v1/background-jobs` 返回准确小写状态，且对终态调用 `POST /api/v1/background-jobs/{id}/cancel` 返回 `ok=false`。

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
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::net::TcpListener;
use tower::ServiceExt;

fn slow_sleep_cmd() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "Start-Sleep -Seconds 25"
    }
    #[cfg(not(target_os = "windows"))]
    {
        "sleep 25"
    }
}

async fn api_json(
    app: &Router,
    method: Method,
    uri: &str,
    body: Option<Value>,
) -> (StatusCode, Value) {
    let req_body = body
        .map(|v| Body::from(v.to_string()))
        .unwrap_or_else(Body::empty);
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 4 * 1024 * 1024)
        .await
        .unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

async fn wait_session_idle(app: &Router, session_id: &str) -> Value {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(15) {
        let (st, snap) = api_json(
            app,
            Method::GET,
            &format!("/api/v1/sessions/{session_id}/snapshot"),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
        if !snap["running"].as_bool().unwrap_or(false) {
            return snap;
        }
        tokio::time::sleep(Duration::from_millis(30)).await;
    }
    panic!("session {session_id} stayed running for >15s");
}

fn sse_tool_call(call_id: &str, name: &str, args_json: &str) -> String {
    let delta = json!({
        "choices": [{
            "delta": {
                "tool_calls": [{
                    "index": 0,
                    "id": call_id,
                    "type": "function",
                    "function": { "name": name, "arguments": args_json }
                }]
            },
            "finish_reason": null
        }]
    });
    let end = json!({
        "choices": [{ "delta": {}, "finish_reason": "tool_calls" }],
        "usage": { "prompt_tokens": 20, "completion_tokens": 10 }
    });
    format!("data: {delta}\n\ndata: {end}\n\ndata: [DONE]\n\n")
}

fn sse_text(content: &str) -> String {
    let delta = json!({
        "choices": [{ "delta": { "content": content }, "finish_reason": null }]
    });
    let end = json!({
        "choices": [{ "delta": {}, "finish_reason": "stop" }],
        "usage": { "prompt_tokens": 20, "completion_tokens": 10 }
    });
    format!("data: {delta}\n\ndata: {end}\n\ndata: [DONE]\n\n")
}

fn extract_last_proc_id(payload: &Value) -> Option<String> {
    let msgs = payload.get("messages")?.as_array()?;
    for msg in msgs.iter().rev() {
        if msg.get("role").and_then(Value::as_str) != Some("tool") {
            continue;
        }
        let text = msg.get("content").and_then(Value::as_str).unwrap_or("");
        if let Some(pos) = text.find("proc_") {
            let candidate: String = text[pos..]
                .chars()
                .take_while(|c| c.is_ascii_alphanumeric() || *c == '_')
                .collect();
            if candidate.len() > 5 {
                return Some(candidate);
            }
        }
    }
    None
}

async fn spawn_dynamic_mock_llm() -> (String, Arc<Mutex<Vec<String>>>) {
    let step = Arc::new(AtomicUsize::new(0));
    let recorded_proc_ids = Arc::new(Mutex::new(Vec::<String>::new()));
    let step_c = Arc::clone(&step);
    let ids_c = Arc::clone(&recorded_proc_ids);

    let router = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<Value>| {
            let step_c = Arc::clone(&step_c);
            let ids_c = Arc::clone(&ids_c);
            async move {
                let idx = step_c.fetch_add(1, Ordering::SeqCst);
                let body = match idx {
                    // Turn 1: 后台短命令 -> job_output(wait_seconds=5) -> job_list -> job_cancel -> 汇报
                    0 => sse_tool_call(
                        "call-bg-fin",
                        "workenv_shell",
                        &json!({
                            "command": "echo e2e_bug0014_finished_ok",
                            "run_in_background": true
                        })
                        .to_string(),
                    ),
                    1 => {
                        let pid = extract_last_proc_id(&payload).expect("proc_id after spawn 1");
                        ids_c.lock().unwrap().push(pid.clone());
                        sse_tool_call(
                            "call-out-fin",
                            "job_output",
                            &json!({ "job_id": pid, "wait_seconds": 5 }).to_string(),
                        )
                    }
                    2 => sse_tool_call("call-list-fin", "job_list", "{}"),
                    3 => {
                        let pid = ids_c.lock().unwrap()[0].clone();
                        sse_tool_call(
                            "call-cancel-fin",
                            "job_cancel",
                            &json!({ "job_id": pid }).to_string(),
                        )
                    }
                    4 => sse_text("已完成终态作业取消校验"),
                    // Turn 2: 后台长命令 -> 连续两次 job_cancel -> 汇报
                    5 => sse_tool_call(
                        "call-bg-run",
                        "workenv_shell",
                        &json!({
                            "command": slow_sleep_cmd(),
                            "run_in_background": true
                        })
                        .to_string(),
                    ),
                    6 => {
                        let pid = extract_last_proc_id(&payload).expect("proc_id after spawn 2");
                        ids_c.lock().unwrap().push(pid.clone());
                        sse_tool_call(
                            "call-cancel-run-1",
                            "job_cancel",
                            &json!({ "job_id": pid }).to_string(),
                        )
                    }
                    7 => {
                        let pid = ids_c.lock().unwrap()[1].clone();
                        sse_tool_call(
                            "call-cancel-run-2",
                            "job_cancel",
                            &json!({ "job_id": pid }).to_string(),
                        )
                    }
                    _ => sse_text("已完成运行中作业双取消校验"),
                };
                ([("content-type", "text/event-stream")], body)
            }
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, router).await;
    });
    (format!("http://127.0.0.1:{}", addr.port()), recorded_proc_ids)
}

#[tokio::test]
async fn live_agent_loop_job_cancel_on_finished_and_running_shell_jobs_e2e() {
    let (mock_base, recorded_ids) = spawn_dynamic_mock_llm().await;
    let data_dir = std::env::temp_dir().join(format!("mio_job_cancel_e2e_{}", uuid::Uuid::new_v4()));
    let default_ws = data_dir.join("workenv").join("default");
    std::fs::create_dir_all(&default_ws).unwrap();

    let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir.clone());
    let state = Arc::new(AppState {
        node_id: "node-job-cancel".into(),
        node_name: "JobCancelE2E".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/p-jc",
        Some(json!({
            "id": "p-jc",
            "name": "Mock",
            "type": "OpenAI",
            "baseUrl": mock_base,
            "apiKey": "k",
            "path": "/chat/completions",
            "enabled": true
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/models/m-jc",
        Some(json!({
            "id": "m-jc",
            "providerId": "p-jc",
            "wireId": "mock-jc",
            "name": "Mock",
            "type": "CHAT"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, created) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({
            "modelId": "m-jc",
            "workspace": { "localTools": ["workenv", "job"] }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = created["id"].as_str().unwrap().to_string();
    kernel
        .interactions()
        .set_permission_direct(&sid, mio_model::SessionPermission::Full);

    // ── Turn 1: 已结束后台 Shell 作业（BUG-0014 主复现）──────────────────────────
    let (st, send1) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [{ "type": "text", "content": "跑一个后台短命令后查看并取消" }]
        })),
    )
    .await;
    assert!(st.is_success(), "send1 failed: {st}");
    assert!(send1["accepted"].as_bool().unwrap());
    let _ = wait_session_idle(&app, &sid).await;

    // ── Turn 2: 运行中后台 Shell 作业连调两次 job_cancel ─────────────────────────
    let (st, send2) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({
            "sessionId": sid,
            "parts": [{ "type": "text", "content": "跑一个后台长命令并连续取消两次" }]
        })),
    )
    .await;
    assert!(st.is_success(), "send2 failed: {st}");
    assert!(send2["accepted"].as_bool().unwrap());
    let _ = wait_session_idle(&app, &sid).await;

    let ids = recorded_ids.lock().unwrap().clone();
    assert_eq!(ids.len(), 2, "expected 2 proc ids, got {ids:?}");
    let fin_id = &ids[0];
    let run_id = &ids[1];

    // 等待 run_id 彻底收口为 cancelled
    let settle_start = Instant::now();
    let mut final_jobs = Value::Null;
    while settle_start.elapsed() < Duration::from_secs(6) {
        let (st, jobs) = api_json(&app, Method::GET, "/api/v1/background-jobs", None).await;
        assert_eq!(st, StatusCode::OK);
        let settled = jobs.as_array().is_some_and(|arr| {
            arr.iter()
                .find(|j| j["id"].as_str() == Some(run_id.as_str()))
                .is_some_and(|j| j["state"].as_str() == Some("cancelled"))
        });
        final_jobs = jobs;
        if settled {
            break;
        }
        tokio::time::sleep(Duration::from_millis(40)).await;
    }

    let arr = final_jobs.as_array().expect("background-jobs array");
    let fin_job = arr
        .iter()
        .find(|j| j["id"].as_str() == Some(fin_id.as_str()))
        .expect("fin_job present");
    assert_eq!(fin_job["state"], "finished");
    assert_eq!(fin_job["exit"], 0);

    let run_job = arr
        .iter()
        .find(|j| j["id"].as_str() == Some(run_id.as_str()))
        .expect("run_job present");
    assert_eq!(run_job["state"], "cancelled");
    assert!(run_job["exit"].is_null());

    // HTTP POST /api/v1/background-jobs/{id}/cancel 对终态作业返回 ok=false
    let (st, cancel_http) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/background-jobs/{fin_id}/cancel"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(cancel_http["ok"], false);

    // 校验落盘时间线内所有工具卡片均已收口（running=false）且文案精确匹配契约
    let tl = kernel.db().get_timeline(&sid).unwrap();
    let mut tool_results: Vec<(String, String, bool)> = Vec::new();
    for msg in &tl.messages {
        for part in &msg.parts {
            if let ChatMessagePart::Tool {
                name,
                content,
                running,
                ..
            } = part
            {
                assert!(!running, "tool card `{name}` stuck running=true");
                tool_results.push((name.clone(), content.clone(), *running));
            }
        }
    }

    let cancel_outputs: Vec<&str> = tool_results
        .iter()
        .filter(|(name, _, _)| name == "job_cancel")
        .map(|(_, content, _)| content.as_str())
        .collect();
    assert_eq!(cancel_outputs.len(), 3, "expected 3 job_cancel cards: {cancel_outputs:?}");
    assert_eq!(
        cancel_outputs[0],
        format!("作业 {fin_id} 已处于 finished，无需取消。")
    );
    assert_eq!(
        cancel_outputs[1],
        format!("已请求取消后台进程作业 {run_id}。")
    );
    assert!(
        cancel_outputs[2] == format!("作业 {run_id} 正在终止中，无需重复取消。")
            || cancel_outputs[2] == format!("作业 {run_id} 已处于 cancelled，无需取消。"),
        "unexpected second cancel output: {}",
        cancel_outputs[2]
    );

    let _ = std::fs::remove_dir_all(&data_dir);
}
