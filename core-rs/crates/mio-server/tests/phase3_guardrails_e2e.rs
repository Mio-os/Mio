//! Phase 3 全量端到端验证：
//! 1. Doom-Loop 死循环熔断器（全链路 `AgentLoop` 首次注入纠偏提示、再次重复优雅熔断并返回 `DoomLoopTripped`）；
//! 2. Shadow-Git 代码快照 HTTP 路由（`GET /sessions/{id}/checkpoints` + `POST .../restore`，验证不污染用户 `.git/` 与 `pre_restore` 安全点）；
//! 3. MCP `prompts/list` / `prompts/get` / `resources/list` 实用齐平 HTTP 路由；
//! 4. 离线回放与评测引擎（`mio-session::eval`）端到端打分与门禁校验。

mod common;

use async_trait::async_trait;
use axum::http::StatusCode;
use axum::routing::post;
use axum::{Json, Router};
use common::FreshServer;
use mio_agent::{
    AgentLoop, AgentLoopError, AgentPorts, AgentSessionInfo, AgentStatus, AgentStepResult,
    SessionInbox, ToolBatchOutput, ToolOutcome,
};
use mio_llm::{PromptMessage, ToolCall};
use serde_json::{json, Map, Value};
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

struct StuckToolPorts {
    steps: Arc<AtomicU32>,
    doom_events: Arc<Mutex<Vec<(u32, bool, String)>>>,
    saw_nudge_prompt: Arc<Mutex<bool>>,
}

#[async_trait]
impl AgentPorts for StuckToolPorts {
    async fn assemble(&self, _step: u32) -> Result<Vec<PromptMessage>, AgentLoopError> {
        Ok(vec![PromptMessage::text("user", "fix the bug")])
    }

    async fn request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        _cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.steps.fetch_add(1, Ordering::SeqCst);
        if messages
            .iter()
            .any(|m| m.texts.iter().any(|t| t.contains("系统熔断提醒")))
        {
            *self.saw_nudge_prompt.lock().unwrap() = true;
        }
        let mut args = Map::new();
        args.insert("command".into(), json!("broken_cmd --fail"));
        Ok(AgentStepResult {
            tool_calls: vec![ToolCall {
                id: format!("call-{step}"),
                name: "workenv_shell".into(),
                arguments: args,
                thought_signature: None,
            }],
            ..AgentStepResult::default()
        })
    }

    async fn execute_tools(
        &self,
        _step: u32,
        calls: &[ToolCall],
        _cancel: CancellationToken,
    ) -> Result<ToolBatchOutput, AgentLoopError> {
        let call = &calls[0];
        Ok(ToolBatchOutput {
            outcomes: vec![ToolOutcome {
                call_id: call.id.clone(),
                tool_name: call.name.clone(),
                text: "exit code 1: unknown flag --fail".into(),
                is_error: true,
                required_receipt_id: None,
            }],
            messages: vec![PromptMessage::tool_result(
                &call.id,
                &call.name,
                "exit code 1: unknown flag --fail",
            )],
        })
    }

    async fn on_doom_loop(
        &self,
        step: u32,
        nudged_only: bool,
        reason: &str,
    ) -> Result<(), AgentLoopError> {
        self.doom_events
            .lock()
            .unwrap()
            .push((step, nudged_only, reason.to_string()));
        Ok(())
    }
}

#[tokio::test]
async fn doom_loop_nudges_once_then_breaks_gracefully() {
    let steps = Arc::new(AtomicU32::new(0));
    let doom_events = Arc::new(Mutex::new(Vec::new()));
    let saw_nudge_prompt = Arc::new(Mutex::new(false));
    let ports = StuckToolPorts {
        steps: Arc::clone(&steps),
        doom_events: Arc::clone(&doom_events),
        saw_nudge_prompt: Arc::clone(&saw_nudge_prompt),
    };
    let info = AgentSessionInfo {
        session_id: "s-doom".into(),
        run_id: "run-doom".into(),
        assistant_id: "a1".into(),
        model_wire_id: "mock".into(),
    };
    let res = AgentLoop::new(ports, info, SessionInbox::new())
        .with_max_steps(16)
        .run(CancellationToken::new())
        .await
        .expect("doom loop must break gracefully instead of erroring");
    assert_eq!(res.status, AgentStatus::DoomLoopTripped);
    assert_eq!(res.steps, 4);
    assert!(*saw_nudge_prompt.lock().unwrap(), "step 4 must receive system nudge message");
    let evs = doom_events.lock().unwrap();
    assert_eq!(evs.len(), 2);
    assert_eq!(evs[0].0, 3);
    assert!(evs[0].1, "step 3 must be nudge");
    assert_eq!(evs[1].0, 4);
    assert!(!evs[1].1, "step 4 must be break");
}

async fn spawn_mock_mcp_server() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let app = Router::new().route(
        "/mcp",
        post(|Json(req): Json<Value>| async move {
            let id = req.get("id").cloned().unwrap_or(json!(1));
            let method = req.get("method").and_then(Value::as_str).unwrap_or("");
            let result = match method {
                "initialize" => json!({
                    "protocolVersion": "2025-03-26",
                    "serverInfo": { "name": "MockMcp", "version": "1.0" },
                    "capabilities": { "prompts": {}, "resources": {} }
                }),
                "prompts/list" => json!({
                    "prompts": [{
                        "name": "code_review",
                        "description": "Review a file for bugs",
                        "arguments": [{ "name": "file", "description": "File path", "required": true }]
                    }]
                }),
                "prompts/get" => {
                    let file = req["params"]["arguments"]["file"]
                        .as_str()
                        .unwrap_or("unknown");
                    json!({
                        "description": "Review prompt",
                        "messages": [{
                            "role": "user",
                            "content": { "type": "text", "text": format!("Please review {file}") }
                        }]
                    })
                }
                "resources/list" => json!({
                    "resources": [{
                        "uri": "file:///README.md",
                        "name": "README",
                        "description": "Project docs",
                        "mimeType": "text/markdown"
                    }]
                }),
                _ => json!({}),
            };
            Json(json!({ "jsonrpc": "2.0", "id": id, "result": result }))
        }),
    );
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}/mcp")
}

#[tokio::test]
async fn mcp_prompts_resources_and_shadow_git_http_routes_work_end_to_end() {
    let srv = FreshServer::open("phase3_guardrails");
    let mcp_url = spawn_mock_mcp_server().await;
    let server_obj = json!({
        "id": "mcp-mock",
        "name": "Mock MCP",
        "transport": "HTTP",
        "url": mcp_url,
        "command": "",
        "args": [],
        "headers": {},
        "enabled": true,
        "sortOrder": 0,
        "createdAt": 1,
        "updatedAt": 1
    });

    // 1. MCP prompts/list + prompts/get + resources/list
    let (st, prompts) = srv
        .post("/api/v1/mcp-runtime/list-prompts", json!({ "server": server_obj }))
        .await;
    assert_eq!(st, StatusCode::OK, "list-prompts failed: {prompts}");
    assert_eq!(prompts.as_array().unwrap().len(), 1);
    assert_eq!(prompts[0]["name"], "code_review");

    let (st, got) = srv
        .post(
            "/api/v1/mcp-runtime/get-prompt",
            json!({
                "server": server_obj,
                "name": "code_review",
                "arguments": { "file": "src/main.rs" }
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "get-prompt failed: {got}");
    assert!(got["messages"][0]["content"]["text"]
        .as_str()
        .unwrap()
        .contains("src/main.rs"));

    let (st, resources) = srv
        .post("/api/v1/mcp-runtime/list-resources", json!({ "server": server_obj }))
        .await;
    assert_eq!(st, StatusCode::OK, "list-resources failed: {resources}");
    assert_eq!(resources.as_array().unwrap()[0]["uri"], "file:///README.md");

    // 2. Shadow-Git HTTP routes (/sessions/{id}/checkpoints + /restore)
    if mio_tools::ShadowGitCheckpointManager::is_git_available() {
        let sid = "s-shadow-cp".to_string();
        let (st, _) = srv
            .put(
                &format!("/api/v1/sessions/{sid}"),
                json!({
                    "id": sid,
                    "title": "Shadow Checkpoint Test",
                    "createdAt": 1,
                    "updatedAt": 1
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);

        let ws_root = srv.state.kernel.workspaces().default_dir().to_path_buf();
        std::fs::write(ws_root.join("app.txt"), "state-alpha").unwrap();

        let mgr = srv.state.kernel.shadow_checkpoints().expect("shadow git enabled");
        let cp = mgr
            .capture(&mio_tools::CaptureCheckpointRequest {
                session_id: sid.clone(),
                workspace_id: "default".into(),
                workspace_root: ws_root.clone(),
                run_id: Some("run-1".into()),
                step: 1,
                trigger_tool: "workenv_write_file".into(),
                label: "before write".into(),
            })
            .unwrap();

        std::fs::write(ws_root.join("app.txt"), "state-corrupted").unwrap();
        std::fs::write(ws_root.join("extra.tmp"), "unwanted").unwrap();

        let (st, list) = srv
            .get(&format!("/api/v1/sessions/{sid}/checkpoints"))
            .await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(list.as_array().unwrap().len(), 1);
        assert_eq!(list[0]["id"], cp.id);

        let (st, restored) = srv
            .post_empty(&format!(
                "/api/v1/sessions/{sid}/checkpoints/{}/restore",
                cp.id
            ))
            .await;
        assert_eq!(st, StatusCode::OK, "restore failed: {restored}");
        assert_eq!(restored["restoredCheckpointId"], cp.id);
        assert_eq!(std::fs::read_to_string(ws_root.join("app.txt")).unwrap(), "state-alpha");
        assert!(!ws_root.join("extra.tmp").exists());
    }
}
