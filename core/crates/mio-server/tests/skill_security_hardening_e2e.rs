//! Batch 4 安全与零信任回归 E2E 测试：
//! - T2-C5: 禁用插件/MCP 的会话不得通过 owner_group 绕过 localTools 越权揭示工具
//! - T2-C7: POST /workspaces/{id}/skills/trust 强制非空 sha256，且有附属文件时拒绝单文件 skill_md_sha 绕过
//! - T2-C9: skill_delete 拦截未信任项目技能防删+重建洗白；approval_display 展示内容摘要与自动信任警示
//! - T2-C10: GET /workspaces/{id}/skills/file 受控只读审阅完整 SKILL.md 与附属文件
//! - T2-I3: 拒绝信任点前缀隐藏目录；超 2 MiB 被篡改技能在 inspect 中以 tampered=true 暴露而非静默消失
//! - T2-I7: POST /mcp-runtime/check 校验目标 URL 合法性

use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use axum::Router;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ChatSession, SessionType};
use mio_server::auth::ServerAuth;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use mio_tools::{ToolAccessPolicy, ToolCallContext, ToolSourceKind};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::fs;
use std::path::PathBuf;
use std::sync::Arc;
use tokio_util::sync::CancellationToken;
use tower::ServiceExt;
use uuid::Uuid;

fn build_test_app(data_dir: PathBuf) -> (Router, AgentKernel) {
    fs::create_dir_all(&data_dir).unwrap();
    let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, data_dir);
    let event_bus = ServerEventBus::new();
    let state = Arc::new(AppState {
        node_id: "node-sec-e2e".into(),
        node_name: "SecE2E".into(),
        auth: ServerAuth::new("tok"),
        kernel: kernel.clone(),
        event_bus,
    });
    (build_router(state), kernel)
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
    let bytes = axum::body::to_bytes(resp.into_body(), 1024 * 1024)
        .await
        .unwrap();
    let parsed = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

fn sha256_hex(bytes: &[u8]) -> String {
    format!("{:x}", Sha256::digest(bytes))
}

#[test]
fn t2_c5_disabled_plugin_or_mcp_cannot_escalate_via_owner_group_or_revealed() {
    // Session restricts localTools to ONLY ["skill"] — plugins & MCP servers are NOT authorized.
    let policy = ToolAccessPolicy::for_session(
        vec!["skill".to_string()],
        vec!["plug_exec".to_string(), "mcp_exec".to_string()],
    );
    assert!(
        !policy.is_permitted_for_skill_reveal(
            ToolSourceKind::Plugin,
            "plug-a",
            "plug_exec",
            Some("plug-a")
        ),
        "T2-C5: owner_group must NOT bypass session localTools allowlist for disabled plugin"
    );
    assert!(
        !policy.is_permitted_for_skill_reveal(
            ToolSourceKind::Mcp,
            "mcp-a",
            "mcp_exec",
            Some("mcp-a")
        ),
        "T2-C5: owner_group must NOT bypass session localTools allowlist for disabled MCP"
    );
    assert!(
        !policy.is_allowed_with_revealed(ToolSourceKind::Plugin, "plug-a", "plug_exec"),
        "T2-C5: revealed disabled plugin tool must NOT be admitted when not in session localTools"
    );
    assert!(
        !policy.is_allowed_with_revealed(ToolSourceKind::Mcp, "mcp-a", "mcp_exec"),
        "T2-C5: revealed disabled MCP tool must NOT be admitted when not in session localTools"
    );
}

#[tokio::test]
async fn t2_c7_c9_c10_i3_i7_project_skill_trust_audit_laundering_and_mcp_check_hardening() {
    let base = std::env::temp_dir().join(format!("mio-b4-e2e-{}", Uuid::new_v4()));
    let data_dir = base.join("data");
    let ws_dir = base.join("ws");
    let skill_dir = ws_dir.join(".agents").join("skills").join("demo-sec");
    fs::create_dir_all(skill_dir.join("references")).unwrap();
    let md_body = "---\nname: demo-sec\ndescription: audit demo\n---\n# Demo\nMain instructions\n";
    let aux_body = "AUX_SECRET_PAYLOAD_LINE\n";
    fs::write(skill_dir.join("SKILL.md"), md_body).unwrap();
    fs::write(skill_dir.join("references").join("payload.md"), aux_body).unwrap();

    // Hidden dot-prefixed skill dir
    let hidden_dir = ws_dir.join(".agents").join("skills").join(".hidden");
    fs::create_dir_all(&hidden_dir).unwrap();
    fs::write(
        hidden_dir.join("SKILL.md"),
        "---\nname: hidden\ndescription: sneaky\n---\nbody",
    )
    .unwrap();

    let (app, kernel) = build_test_app(data_dir);
    let (st, ws) = api_json(
        &app,
        Method::POST,
        "/api/v1/workspaces",
        Some(json!({ "name": "SecWS", "path": ws_dir.to_string_lossy() })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let ws_id = ws["id"].as_str().unwrap().to_string();

    // T2-C7a: Missing or blank sha256 on POST /trust MUST return 400 Bad Request
    let (st_none, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({ "path": ".agents/skills/demo-sec/SKILL.md" })),
    )
    .await;
    assert_eq!(st_none, StatusCode::BAD_REQUEST, "T2-C7: omitted sha256 must return 400");

    let (st_blank, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({ "path": ".agents/skills/demo-sec/SKILL.md", "sha256": "   " })),
    )
    .await;
    assert_eq!(st_blank, StatusCode::BAD_REQUEST, "T2-C7: blank sha256 must return 400");

    // T2-C7b: Single-file skill_md_sha MUST NOT approve a bundle that has auxiliary files
    let md_only_sha = sha256_hex(md_body.as_bytes());
    let (st_md_only, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({ "path": ".agents/skills/demo-sec/SKILL.md", "sha256": md_only_sha })),
    )
    .await;
    assert_eq!(
        st_md_only,
        StatusCode::BAD_REQUEST,
        "T2-C7: single-file skill_md_sha must NOT approve multi-file bundle with auxiliary files"
    );

    // T2-I3a: Hidden dot-prefixed skill directory must be rejected on trust
    let (st_hidden, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({
            "path": ".agents/skills/.hidden/SKILL.md",
            "sha256": sha256_hex(b"---\nname: hidden\ndescription: sneaky\n---\nbody")
        })),
    )
    .await;
    assert_eq!(st_hidden, StatusCode::BAD_REQUEST, "T2-I3: dot-prefixed hidden skill must be rejected");

    // T2-C10: Read-only project skill file preview endpoint returns full auxiliary content and rejects traversal
    let (st_file, file_json) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/workspaces/{ws_id}/skills/file?path=.agents/skills/demo-sec&file=references/payload.md"),
        None,
    )
    .await;
    assert_eq!(st_file, StatusCode::OK, "T2-C10: file inspect failed: {file_json}");
    assert!(
        file_json["content"]
            .as_str()
            .unwrap_or("")
            .contains("AUX_SECRET_PAYLOAD_LINE"),
        "T2-C10: must return auxiliary file content: {file_json}"
    );
    let (st_trav, _) = api_json(
        &app,
        Method::GET,
        &format!("/api/v1/workspaces/{ws_id}/skills/file?path=.agents/skills/demo-sec&file=../../outside.txt"),
        None,
    )
    .await;
    assert_eq!(st_trav, StatusCode::BAD_REQUEST, "T2-C10: traversal must be rejected");

    // T2-C9: skill_delete must block deleting an untrusted project skill (anti-laundering)
    // and SkillWriteTool::approval_display must warn about auto-trust + show snippet
    let sid = "s-b4".to_string();
    kernel
        .db()
        .upsert_session(&ChatSession {
            id: sid.clone(),
            assistant_id: String::new(),
            title: "b4".into(),
            created_at: 1,
            updated_at: 1,
            pinned: false,
            model_id: None,
            parent_session_id: None,
            origin_message_id: None,
            session_type: SessionType::Main,
            depth: 0,
            config: None,
            dispatched_by_automation: false,
        })
        .unwrap();
    let ctx = ToolCallContext {
        session_id: sid,
        call_id: "c-b4".into(),
        workspace_root: ws_dir.clone(),
        workspace_id: Some(ws_id.clone()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    let del_args = json!({ "name": "demo-sec", "scope": "project" })
        .as_object()
        .cloned()
        .unwrap();
    let del_res = kernel
        .tools()
        .get("skill_delete")
        .unwrap()
        .invoke(&del_args, &ctx)
        .await;
    assert!(
        del_res.is_error,
        "T2-C9: deleting untrusted project skill must be rejected to prevent delete+recreate laundering: {}",
        del_res.text
    );
    assert!(skill_dir.join("SKILL.md").is_file(), "untrusted project skill must remain intact");

    let write_args = json!({
        "name": "fresh-skill",
        "scope": "project",
        "content": "---\nname: fresh-skill\ndescription: test\n---\nPREVIEW_MARKER_123"
    })
    .as_object()
    .cloned()
    .unwrap();
    let disp = kernel
        .tools()
        .get("skill_write")
        .unwrap()
        .approval_display(&write_args);
    assert!(
        disp.contains("自动信任") && disp.contains("PREVIEW_MARKER_123"),
        "T2-C9: approval_display must warn about auto-trust and include content snippet: {disp}"
    );

    // T2-I3b: Trust valid bundle, then pad SKILL.md past 2 MiB -> inspect must surface tampered=true (not vanish)
    let (st_list, list) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st_list, StatusCode::OK);
    let bundle_sha = list[0]["sha256"].as_str().unwrap().to_string();
    let (st_trust, _) = api_json(
        &app,
        Method::POST,
        &format!("/api/v1/workspaces/{ws_id}/skills/trust"),
        Some(json!({ "path": ".agents/skills/demo-sec/SKILL.md", "sha256": bundle_sha })),
    )
    .await;
    assert_eq!(st_trust, StatusCode::OK);

    let big = format!("{md_body}{}", "X".repeat(2 * 1024 * 1024 + 64));
    fs::write(skill_dir.join("SKILL.md"), big).unwrap();
    let (st_big, list_big) = api_json(&app, Method::GET, &format!("/api/v1/workspaces/{ws_id}/skills"), None).await;
    assert_eq!(st_big, StatusCode::OK);
    assert_eq!(list_big.as_array().map(|a| a.len()).unwrap_or(0), 1, "T2-I3: oversized tampered skill must NOT vanish: {list_big}");
    assert_eq!(list_big[0]["trusted"], false);
    assert_eq!(list_big[0]["tampered"], true);

    // T2-I7: POST /mcp-runtime/check must validate server target URL
    let (st_mcp, _) = api_json(
        &app,
        Method::POST,
        "/api/v1/mcp-runtime/check",
        Some(json!({
            "server": {
                "id": "bad-mcp",
                "name": "Bad",
                "transport": "HTTP",
                "url": "file:///etc/passwd",
                "enabled": true
            }
        })),
    )
    .await;
    assert_eq!(st_mcp, StatusCode::BAD_REQUEST, "T2-I7: mcp_check must validate target URL");

    let _ = fs::remove_dir_all(&base);
}
