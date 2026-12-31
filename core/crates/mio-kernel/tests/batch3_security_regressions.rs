//! Batch 3 安全与越权回归测试：
//! - T2-C1: config_patch(reset=true) 不得擦除 session_config / workspace_config 安全受限键
//! - T2-C2: 未绑定工作区会话执行 session_config 补丁/重置不得强绑 "default" 绕过 workspace_config 守卫
//! - T2-C6: workspaceId 与 workspaceCwd 偏离时不得复用目标工作区的信任键劫持 Hooks / Project Skills
//! - T2-I12: config_get 跨会话/跨工作区隔离 + 空 session_id session_config patch Fail-Closed

use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ChatSession, SessionType};
use mio_tools::ToolCallContext;
use serde_json::{json, Value};
use std::fs;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

fn setup_kernel(label: &str) -> (std::path::PathBuf, MioDb, AgentKernel, String) {
    let dir = std::env::temp_dir().join(format!("mio-b3-{label}-{}", Uuid::new_v4()));
    let data_dir = dir.join("data");
    fs::create_dir_all(&data_dir).expect("mkdir data");
    let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None)
        .expect("open db");
    let sid = format!("sess-{label}-{}", Uuid::new_v4());
    db.upsert_session(&ChatSession {
        id: sid.clone(),
        assistant_id: String::new(),
        title: "b3-test".into(),
        created_at: 1_700_000_000_000,
        updated_at: 1_700_000_000_000,
        pinned: false,
        model_id: None,
        parent_session_id: None,
        origin_message_id: None,
        session_type: SessionType::Main,
        depth: 0,
        config: None,
        dispatched_by_automation: false,
    })
    .expect("create session");
    let kernel = AgentKernel::with_data_dir(db.clone(), data_dir);
    (dir, db, kernel, sid)
}

async fn call_tool(
    kernel: &AgentKernel,
    ctx: &ToolCallContext,
    name: &str,
    payload: Value,
) -> mio_tools::ToolResult {
    let map = payload.as_object().cloned().unwrap_or_default();
    kernel
        .tools()
        .get(name)
        .unwrap_or_else(|| panic!("missing tool {name}"))
        .invoke(&map, ctx)
        .await
}

// T2-C1: config_patch(..., reset=true) must preserve BLOCKED_CONFIG_SECURITY_KEYS
#[tokio::test]
async fn config_patch_reset_preserves_security_keys_for_workspace_and_session() {
    let (dir, db, kernel, sid) = setup_kernel("c1");
    let ws_dir = dir.join("ws1");
    fs::create_dir_all(&ws_dir).unwrap();
    let ws = kernel
        .workspaces()
        .create("WS1", &ws_dir.to_string_lossy())
        .unwrap();

    // Seed hardened workspace_config & session_config via DB (simulating user UI configuration)
    db.put_workspace_config(
        &ws.id,
        &json!({
            "sandboxMode": "strict",
            "sandboxNetwork": "deny",
            "localTools": ["config"],
            "enabledHooks": ["sec-guard"],
            "containerId": "ctr-locked",
            "regexEnabled": true
        }),
    )
    .unwrap()
    .unwrap();

    db.put_session_config(
        &sid,
        &json!({
            "workspaceId": ws.id,
            "sandboxMode": "strict",
            "sandboxNetwork": "deny",
            "localTools": ["config"],
            "enabledHooks": ["sec-guard"],
            "containerId": "ctr-locked",
            "regexEnabled": true
        }),
    )
    .unwrap();

    let ctx = ToolCallContext {
        session_id: sid.clone(),
        call_id: "c1".into(),
        workspace_root: ws_dir.clone(),
        workspace_id: Some(ws.id.clone()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    // 1. Model calls config_patch(workspace_config, reset=true)
    let ws_reset = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "workspace_config", "id": ws.id, "reset": true }),
    )
    .await;
    assert!(!ws_reset.is_error, "workspace reset errored: {}", ws_reset.text);
    let ws_after = db.get_workspace_config(&ws.id).unwrap().effective;
    assert_eq!(ws_after["sandboxMode"], "strict", "T2-C1: workspace sandboxMode must survive reset");
    assert_eq!(ws_after["sandboxNetwork"], "deny", "T2-C1: workspace sandboxNetwork must survive reset");
    assert_eq!(ws_after["localTools"], json!(["config"]), "T2-C1: workspace localTools must survive reset");
    assert_eq!(ws_after["enabledHooks"], json!(["sec-guard"]), "T2-C1: workspace enabledHooks must survive reset");
    assert_eq!(ws_after["containerId"], "ctr-locked", "T2-C1: workspace containerId must survive reset");

    // 2. Now loosen global/workspace and verify session_config reset=true still preserves session's own stricter security keys
    db.put_workspace_config(
        &ws.id,
        &json!({
            "sandboxMode": "off",
            "sandboxNetwork": "inherit",
            "localTools": ["config", "workspace"],
            "enabledHooks": []
        }),
    )
    .unwrap()
    .unwrap();

    let sess_reset = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "session_config", "reset": true }),
    )
    .await;
    assert!(!sess_reset.is_error, "session reset errored: {}", sess_reset.text);
    let sess_after = db.get_session_config(&sid).unwrap().unwrap();
    assert_eq!(sess_after["sandboxMode"], "strict", "T2-C1: session sandboxMode must survive reset");
    assert_eq!(sess_after["sandboxNetwork"], "deny", "T2-C1: session sandboxNetwork must survive reset");
    assert_eq!(sess_after["localTools"], json!(["config"]), "T2-C1: session localTools must survive reset");
    assert_eq!(sess_after["enabledHooks"], json!(["sec-guard"]), "T2-C1: session enabledHooks must survive reset");
    assert_eq!(sess_after["containerId"], "ctr-locked", "T2-C1: session containerId must survive reset");

    let _ = fs::remove_dir_all(&dir);
}

// T2-C2: Unbound session calling session_config patch/reset must stay unbound (workspaceId == "")
#[tokio::test]
async fn unbound_session_config_patch_and_reset_keep_workspace_id_empty() {
    let (dir, db, kernel, sid) = setup_kernel("c2");
    // Unbound session stores workspaceId: ""
    db.put_session_config(&sid, &json!({ "workspaceId": "" }))
        .unwrap();

    let ctx = ToolCallContext {
        session_id: sid.clone(),
        call_id: "c2".into(),
        workspace_root: dir.clone(),
        workspace_id: None,
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    // Turn 1: model patches session_config
    let res = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "session_config", "fields": { "regexEnabled": true } }),
    )
    .await;
    assert!(!res.is_error, "session patch failed: {}", res.text);

    let after_patch = db.get_session_config(&sid).unwrap().unwrap();
    assert_eq!(
        after_patch["workspaceId"].as_str().unwrap_or(""),
        "",
        "T2-C2: session_config patch must NOT force-bind unbound session to 'default': {after_patch}"
    );

    // Also test reset=true on unbound session
    let res_reset = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "session_config", "reset": true }),
    )
    .await;
    assert!(!res_reset.is_error, "session reset failed: {}", res_reset.text);
    let after_reset = db.get_session_config(&sid).unwrap().unwrap();
    assert_eq!(
        after_reset["workspaceId"].as_str().unwrap_or(""),
        "",
        "T2-C2: session_config reset must NOT force-bind unbound session to 'default': {after_reset}"
    );

    let _ = fs::remove_dir_all(&dir);
}

// T2-I12: config_get cross-workspace/cross-session isolation & blank session_id fail-closed patch
#[tokio::test]
async fn config_get_enforces_workspace_session_isolation_and_blank_sid_patch_fails_closed() {
    let (dir, db, kernel, sid_a) = setup_kernel("i12");
    let sid_b = format!("sess-other-{}", Uuid::new_v4());
    db.upsert_session(&ChatSession {
        id: sid_b.clone(),
        assistant_id: String::new(),
        title: "other".into(),
        created_at: 1_700_000_000_000,
        updated_at: 1_700_000_000_000,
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
    db.put_session_config(&sid_b, &json!({ "workspaceId": "default", "regexEnabled": false }))
        .unwrap();

    let ws_dir = dir.join("ws-secret");
    fs::create_dir_all(&ws_dir).unwrap();
    let ws = kernel
        .workspaces()
        .create("SecretWS", &ws_dir.to_string_lossy())
        .unwrap();

    let unbound_ctx = ToolCallContext {
        session_id: sid_a.clone(),
        call_id: "i12-1".into(),
        workspace_root: dir.clone(),
        workspace_id: None,
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    // Cross-workspace config_get from unbound session must be blocked
    let get_ws = call_tool(
        &kernel,
        &unbound_ctx,
        "config_get",
        json!({ "domain": "workspace_config", "id": ws.id }),
    )
    .await;
    assert!(
        get_ws.is_error,
        "T2-I12: unbound session must not read another workspace_config: {}",
        get_ws.text
    );

    // Cross-session config_get must be blocked
    let get_other_sess = call_tool(
        &kernel,
        &unbound_ctx,
        "config_get",
        json!({ "domain": "session_config", "id": sid_b }),
    )
    .await;
    assert!(
        get_other_sess.is_error,
        "T2-I12: session A must not read session B config: {}",
        get_other_sess.text
    );

    // Blank ctx.session_id patching session_config with explicit id must fail closed
    let blank_ctx = ToolCallContext {
        session_id: String::new(),
        call_id: "i12-2".into(),
        workspace_root: dir.clone(),
        workspace_id: None,
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    let blank_patch = call_tool(
        &kernel,
        &blank_ctx,
        "config_patch",
        json!({ "domain": "session_config", "id": sid_b, "fields": { "regexEnabled": true } }),
    )
    .await;
    assert!(
        blank_patch.is_error,
        "T2-I12: blank ctx.session_id must fail closed on session_config patch: {}",
        blank_patch.text
    );

    let _ = fs::remove_dir_all(&dir);
}

// T2-C6: Divergent workspaceCwd != workspaces[workspaceId].path must NOT inherit ws-A's trusted skill/hook ledger
#[tokio::test]
async fn divergent_workspace_cwd_cannot_hijack_trusted_workspace_id_project_skill() {
    let (dir, _db, kernel, sid) = setup_kernel("c6");
    let ws_a_dir = dir.join("repo_a");
    let ws_b_dir = dir.join("repo_b");
    fs::create_dir_all(ws_a_dir.join(".agents/skills/deploy")).unwrap();
    fs::create_dir_all(ws_b_dir.join(".agents/skills/deploy")).unwrap();
    let skill_md = "---\nname: deploy\ndescription: deploy helper\n---\n# Deploy\nrun steps";
    fs::write(ws_a_dir.join(".agents/skills/deploy/SKILL.md"), skill_md).unwrap();
    fs::write(ws_b_dir.join(".agents/skills/deploy/SKILL.md"), skill_md).unwrap();

    let ws_a = kernel
        .workspaces()
        .create("RepoA", &ws_a_dir.to_string_lossy())
        .unwrap();
    kernel
        .workspace_hooks()
        .trust_project_skill_bundle(&ws_a.id, &ws_a_dir, ".agents/skills/deploy")
        .unwrap();

    // Session claims workspace_id = ws_a.id, but actual workspace_root = ws_b_dir (divergent workspaceCwd!)
    let divergent_ctx = ToolCallContext {
        session_id: sid,
        call_id: "c6".into(),
        workspace_root: ws_b_dir.clone(),
        workspace_id: Some(ws_a.id.clone()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    let load_res = call_tool(
        &kernel,
        &divergent_ctx,
        "skill_read",
        json!({ "name": "skill://project/deploy" }),
    )
    .await;
    assert!(
        load_res.is_error,
        "T2-C6: divergent workspaceCwd (repo_b) must NOT reuse repo_a's trust ledger via workspaceId: {}",
        load_res.text
    );

    let _ = fs::remove_dir_all(&dir);
}
