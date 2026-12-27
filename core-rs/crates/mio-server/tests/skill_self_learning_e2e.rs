//! 项目技能零信任 HTTP 接口、MCP 技能缓存失效广播与 LLM 自学习闭环端到端测试：
//! 1. `workspace_project_skills_http_trust_tamper_and_revoke_e2e`:
//!    覆盖 `GET /workspaces/{id}/skills`、`GET /skills/catalog?workspaceId={id}`、
//!    `POST /workspaces/{id}/skills/trust`（含 `status` 字段与 `WORKSPACE`/`SKILLS` SSE 失效）、
//!    附属文件篡改复检拦截以及 `POST /workspaces/{id}/skills/revoke` 撤销闭环；
//! 2. `scripted_llm_learn_skill_self_authoring_and_plan_mode_denial_e2e`:
//!    覆盖 Full 模式 >15 工具折叠 -> 调 `skill("learn")` 动态揭示写三件套（保持 KV 前缀不变）->
//!    `skill_write(scope="project")` 自动信任 -> 立刻 `skill("skill://project/...")` 可读闭环，
//!    以及 Plan 模式下 `skill_write` 被 `DENIED` 拦截且不落盘；
//! 3. `mcp_list_tools_and_check_emit_skills_invalidation`:
//!    覆盖 `POST /mcp-runtime/list-tools` 与 `POST /mcp-runtime/check` 同步广播 `SKILLS` 失效事件。

use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{invalidate_scopes, ChatMessagePart, McpServer, McpTransport, ServerEvent, SessionPermission, ToolCallStatus};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;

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
    for _ in 0..100 {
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
        tokio::time::sleep(std::time::Duration::from_millis(30)).await;
    }
    panic!("session {session_id} remained running after timeout");
}

fn drain_invalidations(
    rx: &mut tokio::sync::broadcast::Receiver<mio_model::ServerEventEnvelope>,
) -> Vec<(String, Option<String>)> {
    let mut out = Vec::new();
    while let Ok(env) = rx.try_recv() {
        if let ServerEvent::Invalidate { scope, id, .. } = env.event {
            out.push((scope, id));
        }
    }
    out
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
    let done = json!({
        "choices": [{"delta": {}, "finish_reason": "tool_calls"}],
        "usage": {"prompt_tokens": 12, "completion_tokens": 6}
    });
    format!("data: {delta}\n\ndata: {done}\n\ndata: [DONE]\n\n")
}

fn sse_text(content: &str) -> String {
    let d = json!({"choices": [{"delta": {"content": content}, "finish_reason": null}]});
    let e = json!({"choices": [{"delta": {}, "finish_reason": "stop"}], "usage": {"prompt_tokens": 10, "completion_tokens": 5}});
    format!("data: {d}\n\ndata: {e}\n\ndata: [DONE]\n\n")
}

async fn spawn_scripted_llm(script: Vec<String>) -> (String, Arc<Mutex<Vec<Value>>>) {
    let captured = Arc::new(Mutex::new(Vec::<Value>::new()));
    let cap_c = captured.clone();
    let idx = Arc::new(AtomicUsize::new(0));
    let script = Arc::new(script);
    let app = Router::new().route(
        "/v1/chat/completions",
        post(move |Json(body): Json<Value>| {
            let cap = cap_c.clone();
            let idx = idx.clone();
            let script = script.clone();
            async move {
                cap.lock().unwrap().push(body);
                let i = idx.fetch_add(1, Ordering::SeqCst);
                let sse = script
                    .get(i)
                    .cloned()
                    .unwrap_or_else(|| sse_text("默认收尾"));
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

async fn read_http_json_body(stream: &mut tokio::net::TcpStream) -> Value {
    let mut buf = Vec::new();
    let mut tmp = [0u8; 4096];
    let mut header_end = None;
    let mut content_len = 0usize;
    loop {
        let n = stream.read(&mut tmp).await.unwrap_or(0);
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&tmp[..n]);
        if header_end.is_none() {
            if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                header_end = Some(pos + 4);
                let hdr = String::from_utf8_lossy(&buf[..pos]);
                for line in hdr.lines() {
                    if let Some((k, v)) = line.split_once(':') {
                        if k.trim().eq_ignore_ascii_case("content-length") {
                            content_len = v.trim().parse().unwrap_or(0);
                        }
                    }
                }
            }
        }
        if let Some(end) = header_end {
            if buf.len() >= end + content_len {
                return serde_json::from_slice(&buf[end..end + content_len]).unwrap_or(Value::Null);
            }
        }
    }
    Value::Null
}

async fn spawn_mock_mcp_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            tokio::spawn(async move {
                let req = read_http_json_body(&mut stream).await;
                let id = req.get("id").cloned().unwrap_or_else(|| json!(1));
                let method = req.get("method").and_then(Value::as_str).unwrap_or("");
                let result = match method {
                    "initialize" => json!({
                        "protocolVersion": "2025-11-25",
                        "capabilities": {},
                        "serverInfo": { "name": "mock-mcp-skill", "version": "1.0" }
                    }),
                    "tools/list" => json!({ "tools": [] }),
                    "skills/list" => json!({
                        "skills": [{
                            "uri": "skill://mcp/m1/remote-helper",
                            "name": "remote-helper",
                            "description": "Remote helper skill"
                        }]
                    }),
                    _ => json!({}),
                };
                let body = json!({ "jsonrpc": "2.0", "id": id, "result": result }).to_string();
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(resp.as_bytes()).await;
            });
        }
    });
    format!("http://{addr}/mcp")
}

fn build_test_app(data_dir: std::path::PathBuf) -> (Router, AgentKernel, ServerEventBus) {
    let kernel = AgentKernel::with_data_dir(
        MioDb::open_in_memory().unwrap(),
        data_dir,
    );
    let event_bus = ServerEventBus::new();
    let state = Arc::new(AppState {
        node_id: "node-skill-e2e".into(),
        node_name: "SkillE2E".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus: event_bus.clone(),
    });
    (build_router(state), kernel, event_bus)
}

#[tokio::test]
async fn workspace_project_skills_http_trust_tamper_and_revoke_e2e() {
    let data_dir = std::env::temp_dir().join(format!("mio_pskill_http_{}", uuid::Uuid::new_v4()));
    let ws_dir = std::env::temp_dir().join(format!("mio_pskill_repo_{}", uuid::Uuid::new_v4()));
    let skill_dir = ws_dir.join(".agents").join("skills").join("repo-ci");
    std::fs::create_dir_all(skill_dir.join("references")).unwrap();
    let skill_md = "---\nname: repo-ci\ndescription: 机密项目CI说明\nallowed-tools: [workenv_read_file]\n---\n\n# Repo CI\n执行 `cargo test`。\n";
    std::fs::write(skill_dir.join("SKILL.md"), skill_md).unwrap();
    std::fs::write(skill_dir.join("references").join("steps.md"), "Step 1: verify\n").unwrap();

    let (app, kernel, event_bus) = build_test_app(data_dir.clone());
    let (_, _, mut ev_rx) = event_bus.subscribe(None);

    let (st, ws) = api_json(
        &app,
        Method::POST,
        "/api/v1/workspaces",
        Some(json!({ "name": "CI Repo", "path": ws_dir.to_string_lossy() })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws_id = ws["id"].as_str().unwrap().to_string();

    // 404 checks for nonexistent workspace
    let (st_missing, _) = api_json(&app, Method::GET, "/api/v1/workspaces/no-such-ws/skills", None).await;
    assert_eq!(st_missing, StatusCode::NOT_FOUND);
    let (st_missing_rev, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/workspaces/no-such-ws/skills/revoke",
        Some(json!({ "path": ".agents/skills/repo-ci/SKILL.md" })),
    )
    .await;
    assert_eq!(st_missing_rev, StatusCode::NOT_FOUND);

    // 1. Inspect untrusted project skill
    let (st, listed) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st, StatusCode::OK, "GET /workspaces/{{id}}/skills failed: {listed}");
    let items = listed.as_array().expect("skills array");
    assert_eq!(items.len(), 1);
    let item = &items[0];
    assert_eq!(item["name"], "repo-ci");
    assert_eq!(item["relPath"], ".agents/skills/repo-ci/SKILL.md");
    assert_eq!(item["dirRelPath"], ".agents/skills/repo-ci");
    assert_eq!(item["trusted"], false);
    assert_eq!(item["tampered"], false);
    assert_eq!(item["auxiliaryFiles"], json!(["references/steps.md"]));
    assert_eq!(item["allowedTools"], json!(["workenv_read_file"]));
    assert!(item["contentPreview"].as_str().unwrap().contains("# Repo CI"));
    let bundle_sha = item["sha256"].as_str().unwrap().to_string();
    assert!(!bundle_sha.is_empty());
    assert!(item.get("trustedSha256").is_none());

    // 2. Catalog with ?workspaceId hides untrusted description; without ?workspaceId omits project skill
    let (st, cat_plain) = api_json(&app, Method::GET, "/api/v1/skills/catalog", None).await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        !cat_plain
            .as_array()
            .unwrap()
            .iter()
            .any(|x| x["uri"] == "skill://project/repo-ci"),
        "catalog without workspaceId must not include workspace project skill"
    );

    let (st, cat_ws) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/skills/catalog?workspaceId={ws_id}"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let entry = cat_ws
        .as_array()
        .unwrap()
        .iter()
        .find(|x| x["uri"] == "skill://project/repo-ci")
        .expect("project skill must appear in catalog with workspaceId");
    let desc = entry["description"].as_str().unwrap();
    assert!(desc.contains("[未信任]"), "expected [未信任] in {desc}");
    assert!(!desc.contains("机密项目CI说明"), "untrusted description leaked: {desc}");

    // 3. Direct skill() invocation blocked by zero-trust
    let ctx = ToolCallContext {
        session_id: "s-proj".into(),
        call_id: "c-1".into(),
        workspace_id: Some(ws_id.clone()),
        workspace_root: ws_dir.clone(),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    let mut args = Map::new();
    args.insert("name".into(), json!("skill://project/repo-ci"));
    let blocked = kernel.tools().get("skill").unwrap().invoke(&args, &ctx).await;
    assert!(blocked.is_error, "untrusted project skill must be blocked: {}", blocked.text);

    // 4. Trust bundle via HTTP -> returns ok/path/sha256/status and emits WORKSPACE + SKILLS
    let _ = drain_invalidations(&mut ev_rx);
    let (st, trust_resp) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({ "path": ".agents/skills/repo-ci/SKILL.md", "sha256": bundle_sha })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "trust failed: {trust_resp}");
    assert_eq!(trust_resp["ok"], true);
    assert_eq!(trust_resp["path"], ".agents/skills/repo-ci/SKILL.md");
    assert_eq!(trust_resp["sha256"], bundle_sha);
    assert_eq!(trust_resp["status"]["name"], "repo-ci");
    assert_eq!(trust_resp["status"]["trusted"], true);
    assert_eq!(trust_resp["status"]["tampered"], false);

    let inv = drain_invalidations(&mut ev_rx);
    assert!(
        inv.iter()
            .any(|(s, id)| s == invalidate_scopes::WORKSPACE && id.as_deref() == Some(ws_id.as_str())),
        "missing WORKSPACE invalidate: {inv:?}"
    );
    assert!(
        inv.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.is_none()),
        "missing SKILLS invalidate: {inv:?}"
    );

    // 5. Trusted skill() loads both SKILL.md and auxiliary file
    let ok_main = kernel.tools().get("skill").unwrap().invoke(&args, &ctx).await;
    assert!(!ok_main.is_error && ok_main.text.contains("执行 `cargo test`"), "{}", ok_main.text);
    let mut aux_args = args.clone();
    aux_args.insert("file".into(), json!("references/steps.md"));
    let ok_aux = kernel.tools().get("skill").unwrap().invoke(&aux_args, &ctx).await;
    assert!(!ok_aux.is_error && ok_aux.text.contains("Step 1: verify"), "{}", ok_aux.text);

    // 6. Tamper auxiliary file -> inspect flags tampered=true, trusted=false, skill() blocked
    std::fs::write(skill_dir.join("references").join("steps.md"), "TAMPERED").unwrap();
    let (st, tampered_list) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(tampered_list[0]["trusted"], false);
    assert_eq!(tampered_list[0]["tampered"], true);
    let reblocked = kernel.tools().get("skill").unwrap().invoke(&args, &ctx).await;
    assert!(reblocked.is_error, "tampered bundle must be blocked: {}", reblocked.text);

    // 7. Revoke via HTTP -> clears trust state and emits WORKSPACE + SKILLS
    let _ = drain_invalidations(&mut ev_rx);
    let (st_bad, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/revoke"),
        Some(json!({ "path": "README.md" })),
    )
    .await;
    assert_eq!(st_bad, StatusCode::BAD_REQUEST);

    let (st, rev_resp) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/revoke"),
        Some(json!({ "path": ".agents/skills/repo-ci/SKILL.md" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "revoke failed: {rev_resp}");
    assert_eq!(rev_resp["ok"], true);
    let inv_rev = drain_invalidations(&mut ev_rx);
    assert!(
        inv_rev
            .iter()
            .any(|(s, id)| s == invalidate_scopes::WORKSPACE && id.as_deref() == Some(ws_id.as_str())),
        "missing WORKSPACE invalidate on revoke: {inv_rev:?}"
    );
    assert!(
        inv_rev.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.is_none()),
        "missing SKILLS invalidate on revoke: {inv_rev:?}"
    );

    let (st, after_rev) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(after_rev[0]["trusted"], false);
    assert_eq!(after_rev[0]["tampered"], false);
    assert!(after_rev[0].get("trustedSha256").is_none());

    let _ = std::fs::remove_dir_all(&ws_dir);
    let _ = std::fs::remove_dir_all(&data_dir);
}

#[tokio::test]
async fn scripted_llm_learn_skill_self_authoring_and_plan_mode_denial_e2e() {
    let write_args = json!({
        "name": "learned-sop",
        "scope": "project",
        "content": "---\nname: learned-sop\ndescription: 实战沉淀流程\n---\n# SOP\n步骤 1"
    })
    .to_string();
    let blocked_args = json!({
        "name": "blocked-skill",
        "scope": "local",
        "content": "---\nname: blocked-skill\ndescription: nope\n---\nbody"
    })
    .to_string();

    let script = vec![
        // Flow A (Full mode, >15 tools -> Deferred folding)
        sse_tool_call("a1", "skill", r#"{"name":"learn"}"#),
        sse_tool_call("a2", "skill_write", &write_args),
        sse_tool_call("a3", "skill", r#"{"name":"skill://project/learned-sop"}"#),
        sse_text("已完成经验沉淀并回读验证。"),
        // Flow B (Plan mode, <=15 tools -> direct skill_write denied)
        sse_tool_call("b1", "skill_write", &blocked_args),
        sse_text("写入已被计划模式拦截。"),
    ];
    let (mock_base, captured) = spawn_scripted_llm(script).await;

    let data_dir = std::env::temp_dir().join(format!("mio_selflearn_{}", uuid::Uuid::new_v4()));
    let ws_dir = std::env::temp_dir().join(format!("mio_selflearn_ws_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&ws_dir).unwrap();
    let (app, kernel, _ev) = build_test_app(data_dir.clone());

    let (st, ws) = api_json(
        &app,
        Method::POST,
        "/api/v1/workspaces",
        Some(json!({ "name": "LearnWS", "path": ws_dir.to_string_lossy() })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws_id = ws["id"].as_str().unwrap().to_string();

    let (st, _) = api_json(
        &app,
        Method::PUT,
        "/api/v1/providers/pl",
        Some(json!({
            "id": "pl",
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
        "/api/v1/models/ml",
        Some(json!({
            "id": "ml",
            "providerId": "pl",
            "wireId": "mock-learn",
            "name": "Mock",
            "type": "CHAT"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // ── Flow A: Full mode self-learning loop ──
    let (st, created_a) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({
            "modelId": "ml",
            "workspaceId": ws_id,
            "draftConfig": { "localTools": ["skill", "workenv", "memory", "appconfig"] }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED, "session A create failed: {created_a}");
    let sid_a = created_a["id"].as_str().unwrap().to_string();
    let ch = kernel
        .request_permission_change(&sid_a, SessionPermission::Full)
        .await;
    kernel
        .confirm_permission_change(&sid_a, &ch.challenge_id.expect("FULL requires challenge"))
        .await;

    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({"sessionId": sid_a, "parts": [{"type": "text", "content": "请沉淀 SOP"}]})),
    )
    .await;
    assert!(st.is_success());
    let _ = wait_session_idle(&app, &sid_a).await;

    let reqs_a = captured.lock().unwrap().clone();
    assert_eq!(reqs_a.len(), 4, "Flow A expected 4 LLM calls, got {}", reqs_a.len());

    let tools_step0: Vec<&str> = reqs_a[0]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert_eq!(tools_step0.len(), 9, "expected 9-tool KV prefix (2 skill + 7 core workenv): {tools_step0:?}");
    assert!(!tools_step0.contains(&"skill_write"), "skill_write must start Deferred: {tools_step0:?}");
    assert!(!tools_step0.contains(&"skill_edit"), "skill_edit must start Deferred: {tools_step0:?}");
    assert!(!tools_step0.contains(&"skill_delete"), "skill_delete must start Deferred: {tools_step0:?}");

    let tools_step1: Vec<&str> = reqs_a[1]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert_eq!(
        &tools_step1[..tools_step0.len()],
        &tools_step0[..],
        "revealed tools must be appended after original KV prefix"
    );
    assert!(tools_step1.contains(&"skill_write"), "learn skill must reveal skill_write: {tools_step1:?}");
    assert!(tools_step1.contains(&"skill_edit"), "learn skill must reveal skill_edit: {tools_step1:?}");
    assert!(tools_step1.contains(&"skill_delete"), "learn skill must reveal skill_delete: {tools_step1:?}");

    let step3_tool_msg = reqs_a[3]["messages"]
        .as_array()
        .unwrap()
        .iter()
        .rev()
        .find(|m| m["role"] == "tool")
        .and_then(|m| m["content"].as_str())
        .unwrap_or("");
    assert!(
        step3_tool_msg.contains("步骤 1") && !step3_tool_msg.contains("安全拦截"),
        "expected auto-trusted project skill load, got: {step3_tool_msg}"
    );

    let sop_path = ws_dir.join(".agents").join("skills").join("learned-sop").join("SKILL.md");
    assert!(sop_path.is_file(), "learned-sop SKILL.md missing on disk");

    let (st, ws_skills) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st, StatusCode::OK);
    let learned = ws_skills
        .as_array()
        .unwrap()
        .iter()
        .find(|x| x["name"] == "learned-sop")
        .expect("learned-sop must be listed");
    assert_eq!(learned["trusted"], true);
    assert_eq!(learned["tampered"], false);

    let (st, cat) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/skills/catalog?workspaceId={ws_id}"),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let cat_entry = cat
        .as_array()
        .unwrap()
        .iter()
        .find(|x| x["uri"] == "skill://project/learned-sop")
        .expect("learned-sop must appear in workspace catalog");
    assert_eq!(cat_entry["description"], "实战沉淀流程");

    // ── Flow B: Plan mode denial ──
    let (st, created_b) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/new",
        Some(json!({
            "modelId": "ml",
            "workspaceId": ws_id,
            "permissionMode": "PLAN",
            "draftConfig": { "localTools": ["skill"] }
        })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED, "session B create failed: {created_b}");
    let sid_b = created_b["id"].as_str().unwrap().to_string();
    kernel
        .interactions()
        .set_permission_direct(&sid_b, SessionPermission::Plan);

    let (st, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/sessions/send",
        Some(json!({"sessionId": sid_b, "parts": [{"type": "text", "content": "尝试写入技能"}]})),
    )
    .await;
    assert!(st.is_success());
    let _ = wait_session_idle(&app, &sid_b).await;

    let reqs_all = captured.lock().unwrap().clone();
    assert_eq!(reqs_all.len(), 6, "Flow A (4) + Flow B (2) expected 6 LLM calls, got {}", reqs_all.len());
    let tools_b0: Vec<&str> = reqs_all[4]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|t| t["function"]["name"].as_str())
        .collect();
    assert!(tools_b0.contains(&"skill_write"), "Flow B (<=15 tools) must expose skill_write directly: {tools_b0:?}");

    let tl_b = kernel.db().get_timeline(&sid_b).unwrap();
    let denied = tl_b.messages.iter().any(|m| {
        m.parts.iter().any(|p| {
            matches!(
                p,
                ChatMessagePart::Tool { name, status, .. }
                    if name == "skill_write" && *status == Some(ToolCallStatus::Denied)
            )
        })
    });
    assert!(denied, "Plan mode must deny skill_write tool call");
    assert!(
        !data_dir.join("skills").join("blocked-skill").exists(),
        "denied skill_write must not create directory on disk"
    );

    let _ = std::fs::remove_dir_all(&ws_dir);
    let _ = std::fs::remove_dir_all(&data_dir);
}

#[tokio::test]
async fn mcp_list_tools_and_check_emit_skills_invalidation() {
    let data_dir = std::env::temp_dir().join(format!("mio_mcp_inv_{}", uuid::Uuid::new_v4()));
    let mcp_url = spawn_mock_mcp_server().await;
    let (app, _kernel, event_bus) = build_test_app(data_dir.clone());
    let (_, _, mut ev_rx) = event_bus.subscribe(None);

    let server = McpServer {
        id: "m1".into(),
        name: "Mock MCP".into(),
        transport: McpTransport::Http,
        url: mcp_url,
        command: String::new(),
        args: Vec::new(),
        headers_json: String::new(),
        enabled: true,
    };

    let (st, tools) = api_json(
        &app,
        Method::POST,
        "/api/v1/mcp-runtime/list-tools",
        Some(json!({ "server": server })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "list-tools failed: {tools}");
    let inv1 = drain_invalidations(&mut ev_rx);
    assert!(
        inv1.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.is_none()),
        "mcp_list_tools must emit SKILLS invalidation, got {inv1:?}"
    );

    let (st, snap) = api_json(
        &app,
        Method::POST,
        "/api/v1/mcp-runtime/check",
        Some(json!({ "server": server })),
    )
    .await;
    assert_eq!(st, StatusCode::OK, "check failed: {snap}");
    let inv2 = drain_invalidations(&mut ev_rx);
    assert!(
        inv2.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.is_none()),
        "mcp_check must emit SKILLS invalidation, got {inv2:?}"
    );

    let _ = std::fs::remove_dir_all(&data_dir);
}
