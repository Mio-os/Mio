//! BUG-0015 全链路 HTTP + AgentLoop + ContextViewStore 端到端回归测试：
//! 1. `GET /api/v1/tools/catalog` 验证 8 个有状态/阻塞只读工具上报 `access="READ", executionMode="EXCLUSIVE"`，
//!    纯只读工具上报 `access="READ", executionMode="AUTO"`；
//! 2. BUG-0015 主复现：默认 `GUARDED` 模式下单批发送 `[pin, hide, collapse, read_message, restore]`，
//!    严格按调用顺序串行执行、revision 单调递增（1→2→3→4），`restore` 返回 `剩余隐藏=0，折叠段=0，revision=4`，
//!    随后 `context_manage(action='list')` 报告 `revision=4，隐藏=0，折叠段=0，钉选=1` 且零 `status=collapsed`/`status=hidden`；
//! 3. `PLAN` 只读模式下 `context_manage` 全动作免审批直接放行，反例 `context_export_file`（`Write`）被拦截。

use async_trait::async_trait;
use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{message_source, ChatMessagePart, ChatRole};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::{
    BrowserBackend, BrowserTabInfo, DeviceAppEntry, DeviceBackend, DeviceCapabilities,
    DeviceFindOutcome, DeviceForegroundApp, DeviceScreenshot, PlatformAdapters,
};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::net::TcpListener;
use tower::ServiceExt;

struct StubBrowserBackend;

#[async_trait]
impl BrowserBackend for StubBrowserBackend {
    fn is_available(&self) -> bool { true }
    fn backend_name(&self) -> &str { "stub-browser" }
    async fn open(&self, u: &str) -> Result<BrowserTabInfo, String> {
        Ok(BrowserTabInfo { tab_id: "t1".into(), title: "s".into(), url: u.into(), active: true })
    }
    async fn navigate(&self, _: Option<&str>, u: &str) -> Result<BrowserTabInfo, String> { self.open(u).await }
    async fn snapshot(&self, _: Option<&str>) -> Result<String, String> { Ok(String::new()) }
    async fn click(&self, _: Option<&str>, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn type_text(&self, _: Option<&str>, _: &str, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn scroll(&self, _: Option<&str>, _: i32) -> Result<String, String> { Ok("ok".into()) }
    async fn eval_js(&self, _: Option<&str>, _: &str) -> Result<String, String> { Ok("null".into()) }
    async fn screenshot(&self, _: Option<&str>) -> Result<Vec<u8>, String> { Ok(vec![0u8; 4]) }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> { Ok(Vec::new()) }
    async fn back(&self, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn close(&self, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn wait(&self, _: u64) -> Result<String, String> { Ok("ok".into()) }
}

struct StubDeviceBackend;

#[async_trait]
impl DeviceBackend for StubDeviceBackend {
    fn capabilities(&self) -> DeviceCapabilities { DeviceCapabilities::windows() }
    async fn dump_ui(&self, _: bool) -> Result<String, String> { Ok(String::new()) }
    async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> { Ok(DeviceFindOutcome::default()) }
    async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> { Ok("ok".into()) }
    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        Ok(DeviceScreenshot { file_uri: "file:///tmp/a.png".into(), screen_width: 100, screen_height: 100, image_width: 100, image_height: 100 })
    }
    async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> { Ok("ok".into()) }
    async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> { Ok("ok".into()) }
    async fn swipe(&self, _: &str, _: f64) -> Result<String, String> { Ok("ok".into()) }
    async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
    async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> { Ok("ok".into()) }
    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        Ok(DeviceForegroundApp { app_id: "s".into(), activity_or_process: "s".into(), window_title: "s".into() })
    }
    async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> { Ok(Vec::new()) }
    async fn get_app_info(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn launch_app(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn open_url(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn clipboard_get(&self) -> Result<Option<String>, String> { Ok(None) }
    async fn clipboard_set(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
    async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> { Ok("ok".into()) }
}

async fn api_json(app: &Router, method: Method, uri: &str, body: Option<Value>) -> (StatusCode, Value) {
    let req_body = body.map(|v| Body::from(v.to_string())).unwrap_or_else(Body::empty);
    let req = Request::builder()
        .method(method)
        .uri(uri)
        .header("authorization", "Bearer tok")
        .header("content-type", "application/json")
        .body(req_body)
        .unwrap();
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = axum::body::to_bytes(resp.into_body(), 4 * 1024 * 1024).await.unwrap();
    (status, serde_json::from_slice(&bytes).unwrap_or(Value::Null))
}

async fn wait_session_idle(app: &Router, session_id: &str) -> Value {
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(15) {
        let (st, snap) = api_json(app, Method::GET, &format!("/api/v1/sessions/{session_id}/snapshot"), None).await;
        assert_eq!(st, StatusCode::OK);
        if !snap["running"].as_bool().unwrap_or(false) {
            return snap;
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }
    panic!("session {session_id} stayed running for >15s");
}

fn sse_tool_batch(calls: &[(&str, &str, Value)]) -> String {
    let items: Vec<Value> = calls
        .iter()
        .enumerate()
        .map(|(i, (id, name, args))| json!({ "index": i, "id": id, "type": "function", "function": { "name": name, "arguments": args.to_string() } }))
        .collect();
    let d = json!({ "choices": [{ "delta": { "tool_calls": items }, "finish_reason": null }] });
    let e = json!({ "choices": [{ "delta": {}, "finish_reason": "tool_calls" }], "usage": { "prompt_tokens": 20, "completion_tokens": 10 } });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

fn sse_text(content: &str) -> String {
    let d = json!({ "choices": [{ "delta": { "content": content }, "finish_reason": null }] });
    let e = json!({ "choices": [{ "delta": {}, "finish_reason": "stop" }], "usage": { "prompt_tokens": 20, "completion_tokens": 10 } });
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

async fn spawn_mock_llm(m1: String, m2: String, m3: String, m4: String) -> (String, Arc<Mutex<Vec<Value>>>) {
    let step = Arc::new(AtomicUsize::new(0));
    let recorded = Arc::new(Mutex::new(Vec::<Value>::new()));
    let (step_c, rec_c) = (Arc::clone(&step), Arc::clone(&recorded));

    let router = Router::new().route(
        "/chat/completions",
        post(move |Json(payload): Json<Value>| {
            let (step_c, rec_c) = (Arc::clone(&step_c), Arc::clone(&rec_c));
            let (m1, m2, m3, m4) = (m1.clone(), m2.clone(), m3.clone(), m4.clone());
            async move {
                rec_c.lock().unwrap().push(payload);
                let body = match step_c.fetch_add(1, Ordering::SeqCst) {
                    // Turn 1 (GUARDED): exact BUG-0015 batch [pin, hide, collapse, read_message, restore]
                    0 => sse_tool_batch(&[
                        ("cm-0-pin", "context_manage", json!({ "action": "pin", "message_ids": [m1] })),
                        ("cm-1-hide", "context_manage", json!({ "action": "hide", "message_ids": [m2] })),
                        ("cm-2-collapse", "context_manage", json!({
                            "action": "collapse", "from_message_id": m3, "to_message_id": m4, "summary": "folded span summary"
                        })),
                        ("cm-3-read", "context_manage", json!({ "action": "read_message", "message_id": m2 })),
                        ("cm-4-restore", "context_manage", json!({ "action": "restore" })),
                    ]),
                    1 => sse_tool_batch(&[("cm-5-list", "context_manage", json!({ "action": "list" }))]),
                    2 => sse_text("GUARDED 批次验证完成"),
                    // Turn 2 (PLAN): context_manage runs without approval while Write export is rejected
                    3 => sse_tool_batch(&[
                        ("plan-0-collapse", "context_manage", json!({
                            "action": "collapse", "from_message_id": m3, "to_message_id": m4, "summary": "plan fold"
                        })),
                        ("plan-1-restore", "context_manage", json!({ "action": "restore" })),
                        ("plan-2-list", "context_manage", json!({ "action": "list" })),
                        ("plan-3-export-denied", "context_export_file", json!({ "message_id": m2, "target_path": "should_be_blocked.txt" })),
                    ]),
                    _ => sse_text("PLAN 模式验证完成"),
                };
                ([("content-type", "text/event-stream")], body)
            }
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move { let _ = axum::serve(listener, router).await; });
    (format!("http://127.0.0.1:{}", addr.port()), recorded)
}

#[tokio::test]
async fn bug0015_context_manage_batch_runs_in_strict_order_and_catalog_exposes_execution_modes() {
    let data_dir = std::env::temp_dir().join(format!("mio_bug0015_e2e_{}", uuid::Uuid::new_v4()));
    let default_ws = data_dir.join("workenv").join("default");
    std::fs::create_dir_all(&default_ws).unwrap();

    let mut platform = PlatformAdapters::minimal(std::env::consts::OS);
    platform.browser = Some(Arc::new(StubBrowserBackend));
    platform.device = Some(Arc::new(StubDeviceBackend));

    let kernel = AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), data_dir.clone(), platform);
    let state = Arc::new(AppState {
        node_id: "node-bug0015".into(),
        node_name: "Bug0015E2E".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: ServerEventBus::new(),
    });
    let app = build_router(state);

    // 1. Verify GET /api/v1/tools/catalog reports exact access & executionMode
    let (st, cat_val) = api_json(&app, Method::GET, "/api/v1/tools/catalog", None).await;
    assert_eq!(st, StatusCode::OK);
    let catalog: HashMap<String, Value> = cat_val
        .as_array()
        .expect("catalog array")
        .iter()
        .filter_map(|v| Some((v["name"].as_str()?.to_string(), v.clone())))
        .collect();

    for excl_name in [
        "context_manage", "search_tools", "skill", "read_tool_output",
        "ask_user_question", "browser_screenshot", "browser_wait", "device_wait_for",
    ] {
        let entry = catalog.get(excl_name).unwrap_or_else(|| panic!("missing {excl_name} in catalog"));
        assert_eq!(entry["access"], "READ", "{excl_name} access mismatch");
        assert_eq!(entry["executionMode"], "EXCLUSIVE", "{excl_name} executionMode mismatch");
    }
    for pure_name in [
        "workenv_read_file", "workenv_glob", "workenv_grep", "workenv_list_files",
        "memory_read", "todo_read", "agent_list", "job_list",
    ] {
        let entry = catalog.get(pure_name).unwrap_or_else(|| panic!("missing {pure_name} in catalog"));
        assert_eq!(entry["access"], "READ", "{pure_name} access mismatch");
        assert_eq!(entry["executionMode"], "AUTO", "{pure_name} executionMode mismatch");
    }

    // 2. Create session and seed 4 baseline history messages
    let (st, created) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({ "modelId": "m-cm", "workspace": { "localTools": ["context_view"] } })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let sid = created["id"].as_str().unwrap().to_string();

    let m1 = kernel.db().append_user(&sid, "m-seed-1", &[ChatMessagePart::Text { content: "MSG_ONE_PIN_ME".into() }], message_source::USER).unwrap();
    let m2 = kernel.db().append_assistant(&sid, "m-seed-2", &[ChatMessagePart::Text { content: "MSG_TWO_READ_AND_HIDE".into() }], Some("m-cm"), 1001, Some(1002)).unwrap();
    let m3 = kernel.db().append_user(&sid, "m-seed-3", &[ChatMessagePart::Text { content: "MSG_THREE_COLLAPSE_START".into() }], message_source::USER).unwrap();
    let m4 = kernel.db().append_assistant(&sid, "m-seed-4", &[ChatMessagePart::Text { content: "MSG_FOUR_COLLAPSE_END".into() }], Some("m-cm"), 1003, Some(1004)).unwrap();

    let (mock_base, recorded_reqs) = spawn_mock_llm(m1.id.clone(), m2.id.clone(), m3.id.clone(), m4.id.clone()).await;

    let (st, _) = api_json(&app, Method::PUT, "/api/v1/providers/p-cm", Some(json!({
        "id": "p-cm", "name": "Mock", "type": "OpenAI", "baseUrl": mock_base, "apiKey": "k", "path": "/chat/completions", "enabled": true
    }))).await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = api_json(&app, Method::PUT, "/api/v1/models/m-cm", Some(json!({
        "id": "m-cm", "providerId": "p-cm", "wireId": "mock-cm", "name": "Mock", "type": "CHAT"
    }))).await;
    assert_eq!(st, StatusCode::OK);

    // 3. Turn 1 in default GUARDED mode (NO approval responder): BUG-0015 batch repro
    let (st, perm_before) = api_json(&app, Method::GET, &format!("/api/v1/sessions/{sid}/permission"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(perm_before["mode"], "GUARDED");

    let (st, send1) = api_json(&app, Method::POST, "/api/v1/sessions/send", Some(json!({
        "sessionId": sid,
        "parts": [{ "type": "text", "content": "执行 BUG-0015 context_manage 批次" }]
    }))).await;
    assert!(st.is_success(), "send1 failed: {st}");
    assert!(send1["accepted"].as_bool().unwrap());
    let _ = wait_session_idle(&app, &sid).await;

    let tl = kernel.db().get_timeline(&sid).unwrap();
    let turn1_msg = tl.messages.iter().rev().find(|m| m.role == ChatRole::Assistant).expect("turn1 msg");
    let tool_parts: Vec<(&str, &str, bool)> = turn1_msg
        .parts
        .iter()
        .filter_map(|p| match p {
            ChatMessagePart::Tool { name, content, running, .. } => Some((name.as_str(), content.as_str(), *running)),
            _ => None,
        })
        .collect();
    assert_eq!(tool_parts.len(), 6, "expected 5 batch calls + 1 list call: {tool_parts:?}");
    for (name, content, running) in &tool_parts {
        assert!(!running, "tool card {name} must finish (running=false)");
        assert!(!content.contains("拒绝") && !content.contains("只读"), "unexpected denial in {name}: {content}");
    }

    assert!(tool_parts[0].1.contains("revision=1"), "pin rev mismatch: {}", tool_parts[0].1);
    assert!(tool_parts[1].1.contains("revision=2"), "hide rev mismatch: {}", tool_parts[1].1);
    assert!(tool_parts[2].1.contains("已无损折叠 2 条消息") && tool_parts[2].1.contains("revision=3"), "collapse rev mismatch: {}", tool_parts[2].1);
    assert!(tool_parts[3].1.contains("MSG_TWO_READ_AND_HIDE"), "read_message mismatch: {}", tool_parts[3].1);
    assert!(tool_parts[4].1.contains("剩余隐藏=0，折叠段=0，revision=4"), "restore must run AFTER collapse at rev=4: {}", tool_parts[4].1);

    let list_text = tool_parts[5].1;
    assert!(list_text.contains("revision=4，隐藏=0，折叠段=0，钉选=1"), "list summary mismatch: {list_text}");
    assert!(!list_text.contains("status=collapsed"), "BUG-0015 regression: collapsed span remained:\n{list_text}");
    assert!(!list_text.contains("status=hidden"), "hidden message remained:\n{list_text}");
    assert!(list_text.contains(&format!("id={} |", m1.id)) && list_text.contains("status=pinned"));

    let final_view = kernel.context_views().get(&sid);
    assert_eq!(final_view.revision, 4);
    assert!(final_view.hidden_ids.is_empty());
    assert!(final_view.collapsed_spans.is_empty());
    assert_eq!(final_view.pinned_ids.len(), 1);
    assert!(final_view.pinned_ids.contains(&m1.id));

    // 4. Turn 2 in PLAN (read-only) mode: context_manage allowed, context_export_file rejected
    let (st, plan_perm) = api_json(&app, Method::POST, &format!("/api/v1/sessions/{sid}/permission"), Some(json!({ "mode": "PLAN" }))).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(plan_perm["mode"], "PLAN");

    let (st, send2) = api_json(&app, Method::POST, "/api/v1/sessions/send", Some(json!({
        "sessionId": sid,
        "parts": [{ "type": "text", "content": "验证 PLAN 模式下 context_manage 放行与写入拦截" }]
    }))).await;
    assert!(st.is_success(), "send2 failed: {st}");
    assert!(send2["accepted"].as_bool().unwrap());
    let _ = wait_session_idle(&app, &sid).await;

    let tl2 = kernel.db().get_timeline(&sid).unwrap();
    let turn2_msg = tl2.messages.iter().rev().find(|m| m.role == ChatRole::Assistant).expect("turn2 msg");
    let turn2_tools: Vec<(&str, &str, bool)> = turn2_msg
        .parts
        .iter()
        .filter_map(|p| match p {
            ChatMessagePart::Tool { name, content, running, .. } => Some((name.as_str(), content.as_str(), *running)),
            _ => None,
        })
        .collect();
    assert_eq!(turn2_tools.len(), 4, "expected 4 PLAN mode tool calls: {turn2_tools:?}");
    assert!(!turn2_tools[0].2 && turn2_tools[0].1.contains("revision=5"));
    assert!(!turn2_tools[1].2 && turn2_tools[1].1.contains("剩余隐藏=0，折叠段=0，revision=6"));
    assert!(!turn2_tools[2].2 && turn2_tools[2].1.contains("revision=6，隐藏=0，折叠段=0，钉选=1"));
    assert!(!turn2_tools[3].2 && turn2_tools[3].1.contains("PLAN"), "export must be blocked in PLAN: {}", turn2_tools[3].1);
    assert!(!default_ws.join("should_be_blocked.txt").exists());
    assert!(kernel.interactions().snapshot_interactions(&sid).0.is_empty());
    assert!(recorded_reqs.lock().unwrap().len() >= 5);

    let _ = std::fs::remove_dir_all(&data_dir);
}
