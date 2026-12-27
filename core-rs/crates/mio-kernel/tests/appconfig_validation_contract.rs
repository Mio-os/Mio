//! BUG-0020 回归契约测试：`config_create` / `config_patch` 嵌套 `fields` 严格白名单与 URL/正则/领域语义校验。

use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{ChatSession, SessionType};
use mio_tools::ToolCallContext;
use serde_json::{json, Value};
use std::fs;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

fn setup_kernel(label: &str) -> (std::path::PathBuf, MioDb, AgentKernel, ToolCallContext) {
    let dir = std::env::temp_dir().join(format!("mio-appconfig-{label}-{}", Uuid::new_v4()));
    let ws = dir.join("workspace");
    fs::create_dir_all(&ws).expect("mkdir ws");
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("open db");
    let session_id = format!("sess-{label}-{}", Uuid::new_v4());
    db.upsert_session(&ChatSession {
        id: session_id.clone(),
        assistant_id: String::new(),
        title: "appconfig-test".into(),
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
    let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
    let ctx = ToolCallContext {
        session_id,
        call_id: format!("call-{}", Uuid::new_v4()),
        workspace_root: ws,
        workspace_id: Some("default".into()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };
    (dir, db, kernel, ctx)
}

async fn call_tool(
    kernel: &AgentKernel,
    ctx: &ToolCallContext,
    name: &str,
    payload: Value,
) -> mio_tools::ToolResult {
    kernel
        .tools()
        .get(name)
        .unwrap_or_else(|| panic!("missing tool {name}"))
        .invoke(payload.as_object().expect("json object"), ctx)
        .await
}

#[tokio::test]
async fn config_create_and_patch_reject_unknown_nested_fields_and_return_legal_list() {
    let (dir, db, kernel, ctx) = setup_kernel("unknown-fields");

    // 1. assistant create 夹带幻觉字段：必拦截、列未知键 + 合法字段清单、且不落库
    let bad_assistant = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "assistant",
            "fields": { "name": "x", "hallucinatedField": 123 }
        }),
    )
    .await;
    assert!(bad_assistant.is_error, "expected err: {}", bad_assistant.text);
    assert!(
        bad_assistant.text.contains("hallucinatedField")
            && bad_assistant.text.contains("合法字段")
            && bad_assistant.text.contains("description"),
        "unexpected error text: {}",
        bad_assistant.text
    );
    assert!(
        db.list_assistants()
            .unwrap()
            .into_iter()
            .all(|a| a.name != "x"),
        "rejected assistant must not be persisted"
    );

    // 2. 先创建合法助手，再测试 config_patch 夹带幻觉字段与尝试在 fields 内改 id
    let ok_assistant = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "assistant",
            "fields": { "id": "a-strict-1", "name": "StrictBot", "description": "orig" }
        }),
    )
    .await;
    assert!(!ok_assistant.is_error, "create failed: {}", ok_assistant.text);

    let bad_patch = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "assistant",
            "id": "a-strict-1",
            "fields": { "description": "mutated", "hallucinatedField": 123 }
        }),
    )
    .await;
    assert!(bad_patch.is_error, "expected err: {}", bad_patch.text);
    assert!(
        bad_patch.text.contains("hallucinatedField")
            && bad_patch.text.contains("合法字段")
            && bad_patch.text.contains("personality"),
        "unexpected patch error: {}",
        bad_patch.text
    );
    assert_eq!(
        db.get_assistant("a-strict-1").unwrap().unwrap().description,
        "orig",
        "rejected patch must not mutate DB"
    );

    // 3. 覆盖其余所有写域的未知嵌套字段拒绝：provider / model / preset(含 entries) / regex / regex_group / global_config / session_config
    let create_cases = [
        (
            "provider",
            json!({ "name": "P", "type": "OpenAI", "hallucinatedField": 1 }),
            "baseUrl",
        ),
        (
            "model",
            json!({ "providerId": "p1", "wireId": "gpt", "name": "M", "hallucinatedField": 1 }),
            "wireId",
        ),
        (
            "preset",
            json!({ "name": "Pr", "hallucinatedField": 1 }),
            "squashSystemMessages",
        ),
        (
            "preset",
            json!({
                "name": "PrEntry",
                "entries": [{ "entryIndex": 0, "identifier": "main", "hallucinatedEntryKey": true }]
            }),
            "identifier",
        ),
        (
            "regex",
            json!({ "name": "Rx", "findRegex": "foo", "hallucinatedField": 1 }),
            "findRegex",
        ),
        (
            "regex_group",
            json!({ "name": "Grp", "hallucinatedField": 1 }),
            "ownerAssistantId",
        ),
    ];
    for (domain, fields, expected_legal) in create_cases {
        let res = call_tool(
            &kernel,
            &ctx,
            "config_create",
            json!({ "domain": domain, "fields": fields }),
        )
        .await;
        assert!(
            res.is_error && res.text.contains("hallucinated") && res.text.contains(expected_legal),
            "domain={domain} must reject unknown field and list legal fields, got: {}",
            res.text
        );
    }

    for domain in ["global_config", "session_config"] {
        // 未知字段拒收并返回合法字段列表
        let unk = call_tool(
            &kernel,
            &ctx,
            "config_patch",
            json!({ "domain": domain, "fields": { "hallucinatedField": 123 } }),
        )
        .await;
        assert!(
            unk.is_error
                && unk.text.contains("hallucinatedField")
                && unk.text.contains("regexEnabled"),
            "{domain} unknown key error unexpected: {}",
            unk.text
        );

        // 安全字段拦截保持高优先级
        for sec in ["localTools", "sandboxMode", "enabledPlugins"] {
            let blocked = call_tool(
                &kernel,
                &ctx,
                "config_patch",
                json!({ "domain": domain, "fields": { sec: "evil" } }),
            )
            .await;
            assert!(
                blocked.is_error && blocked.text.contains("安全拦截"),
                "{domain} security block broken for {sec}: {}",
                blocked.text
            );
        }

        // 类型与数值越界拦截
        let bad_type = call_tool(
            &kernel,
            &ctx,
            "config_patch",
            json!({ "domain": domain, "fields": { "regexEnabled": "not-a-bool" } }),
        )
        .await;
        assert!(bad_type.is_error, "{domain} bad type must fail");

        let bad_range = call_tool(
            &kernel,
            &ctx,
            "config_patch",
            json!({ "domain": domain, "fields": { "compressTriggerPercent": 999 } }),
        )
        .await;
        assert!(bad_range.is_error, "{domain} out-of-range int must fail");
    }

    // session_config reset=true 无 fields 放行；无 reset 空 fields 报错
    let empty_no_reset = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "session_config", "fields": {} }),
    )
    .await;
    assert!(empty_no_reset.is_error);

    let reset_ok = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({ "domain": "session_config", "reset": true }),
    )
    .await;
    assert!(!reset_ok.is_error, "reset=true failed: {}", reset_ok.text);

    let _ = fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn provider_base_url_and_regex_pattern_reject_dirty_inputs_and_accept_valid_lifecycle() {
    let (dir, db, kernel, ctx) = setup_kernel("url-regex");

    // --- 反例 1：provider.baseUrl 非法地址在 create 与 patch 均立即拦截 ---
    for bad_url in [
        "not-a-url",
        "javascript:alert(1)",
        "ftp://example.com/v1",
        "https://api.example.com/v1 bad",
        "http://",
    ] {
        let res = call_tool(
            &kernel,
            &ctx,
            "config_create",
            json!({
                "domain": "provider",
                "fields": { "name": "BadProv", "type": "OpenAI", "baseUrl": bad_url }
            }),
        )
        .await;
        assert!(
            res.is_error && res.text.contains("Base URL"),
            "provider create must reject {bad_url:?}, got: {}",
            res.text
        );
    }
    assert!(
        db.list_providers()
            .unwrap()
            .into_iter()
            .all(|p| p.name != "BadProv"),
        "invalid providers must never be persisted"
    );

    // 正例：合法 provider 创建（含显式 null 可选字段）→ 更新有效 URL → 拒绝非法 URL patch → 删除
    let ok_prov = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "provider",
            "fields": {
                "id": "prov-valid-1",
                "name": "ValidProv",
                "type": "OpenAI",
                "baseUrl": "https://example.com/v1",
                "apiKey": "sk-secret-value-1234",
                "path": null,
                "enabled": null
            }
        }),
    )
    .await;
    assert!(!ok_prov.is_error, "valid provider create failed: {}", ok_prov.text);

    let bad_prov_patch = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "provider",
            "id": "prov-valid-1",
            "fields": { "baseUrl": "javascript:alert(1)" }
        }),
    )
    .await;
    assert!(
        bad_prov_patch.is_error && bad_prov_patch.text.contains("Base URL"),
        "provider patch must reject javascript URL: {}",
        bad_prov_patch.text
    );
    assert_eq!(
        db.get_provider("prov-valid-1").unwrap().unwrap().base_url,
        "https://example.com/v1",
        "rejected patch must keep original baseUrl"
    );

    let ok_prov_patch = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "provider",
            "id": "prov-valid-1",
            "fields": { "baseUrl": "https://api.example.org/v1" }
        }),
    )
    .await;
    assert!(!ok_prov_patch.is_error, "valid provider patch failed: {}", ok_prov_patch.text);
    assert_eq!(
        db.get_provider("prov-valid-1").unwrap().unwrap().base_url,
        "https://api.example.org/v1"
    );

    // 留空 baseUrl（走协议默认）合法
    let default_url_prov = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "provider",
            "fields": { "id": "prov-default-1", "name": "DefaultUrlProv", "type": "Claude", "baseUrl": "" }
        }),
    )
    .await;
    assert!(!default_url_prov.is_error, "empty baseUrl should succeed: {}", default_url_prov.text);

    // --- 反例 2：regex.findRegex 非法正则在 create 与 patch 均立即拦截 ---
    for bad_rx in ["[unclosed", "(unclosed", "   ", "/foo/z"] {
        let res = call_tool(
            &kernel,
            &ctx,
            "config_create",
            json!({
                "domain": "regex",
                "fields": { "name": "BadRx", "findRegex": bad_rx, "placement": ["AI_OUTPUT"] }
            }),
        )
        .await;
        assert!(
            res.is_error,
            "regex create must reject {bad_rx:?}, got: {}",
            res.text
        );
    }
    assert!(
        db.list_global_regex_scripts()
            .unwrap()
            .into_iter()
            .all(|r| r.name != "BadRx"),
        "invalid regex must never be persisted"
    );

    // 正例：合法 regex 创建 → 拒绝非法 findRegex patch → 合法 patch → 删除
    let ok_rx = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "regex",
            "fields": {
                "id": "rx-valid-1",
                "name": "ValidRx",
                "findRegex": "foo\\d+",
                "replaceString": "bar",
                "placement": ["AI_OUTPUT"],
                "minDepth": null,
                "maxDepth": null
            }
        }),
    )
    .await;
    assert!(!ok_rx.is_error, "valid regex create failed: {}", ok_rx.text);

    let bad_rx_patch = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "regex",
            "id": "rx-valid-1",
            "fields": { "findRegex": "[unclosed" }
        }),
    )
    .await;
    assert!(bad_rx_patch.is_error, "regex patch must reject [unclosed: {}", bad_rx_patch.text);
    assert_eq!(
        db.get_regex_script("rx-valid-1").unwrap().unwrap().find_regex,
        "foo\\d+"
    );

    let ok_rx_patch = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "regex",
            "id": "rx-valid-1",
            "fields": { "findRegex": "/<think>[\\s\\S]*?<\\/think>/gi" }
        }),
    )
    .await;
    assert!(!ok_rx_patch.is_error, "valid regex patch failed: {}", ok_rx_patch.text);

    // --- 反例 3：model 参数越界与非法 capabilityConfig ---
    let bad_model = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "model",
            "fields": {
                "providerId": "prov-valid-1",
                "wireId": "gpt-4o",
                "name": "BadModel",
                "temperature": 5.0
            }
        }),
    )
    .await;
    assert!(bad_model.is_error && bad_model.text.contains("temperature"));

    let bad_cap = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "model",
            "fields": {
                "providerId": "prov-valid-1",
                "wireId": "gpt-4o",
                "name": "BadCap",
                "capabilityConfig": "not-json"
            }
        }),
    )
    .await;
    assert!(bad_cap.is_error && bad_cap.text.contains("capabilityConfig"));

    // --- 正例：assistant 完整 create / patch / delete ---
    let ok_ast = call_tool(
        &kernel,
        &ctx,
        "config_create",
        json!({
            "domain": "assistant",
            "fields": {
                "id": "ast-life-1",
                "name": "LifecycleBot",
                "description": "v1",
                "avatar": null,
                "alternateGreetings": ["hi"]
            }
        }),
    )
    .await;
    assert!(!ok_ast.is_error, "assistant create failed: {}", ok_ast.text);

    let patch_ast = call_tool(
        &kernel,
        &ctx,
        "config_patch",
        json!({
            "domain": "assistant",
            "id": "ast-life-1",
            "fields": { "description": "v2", "mesExamples": "<START>" }
        }),
    )
    .await;
    assert!(!patch_ast.is_error, "assistant patch failed: {}", patch_ast.text);
    let saved_ast = db.get_assistant("ast-life-1").unwrap().unwrap();
    assert_eq!(saved_ast.description, "v2");
    assert_eq!(saved_ast.mes_examples, "<START>");

    for (domain, id) in [
        ("assistant", "ast-life-1"),
        ("regex", "rx-valid-1"),
        ("provider", "prov-valid-1"),
        ("provider", "prov-default-1"),
    ] {
        let del = call_tool(&kernel, &ctx, "config_delete", json!({ "domain": domain, "id": id })).await;
        assert!(!del.is_error, "delete {domain}/{id} failed: {}", del.text);
    }

    let _ = fs::remove_dir_all(&dir);
}

fn collect_invalidations(
    rx: &mut tokio::sync::broadcast::Receiver<mio_model::ServerEvent>,
) -> Vec<(String, Option<String>)> {
    let mut out = Vec::new();
    while let Ok(ev) = rx.try_recv() {
        if let mio_model::ServerEvent::Invalidate { scope, id, .. } = ev {
            out.push((scope, id));
        }
    }
    out
}

#[tokio::test]
async fn session_config_reset_and_null_patch_preserve_workspace_binding() {
    let (dir, db, kernel, _ctx) = setup_kernel("session-ws");
    let custom_ws_dir = std::env::temp_dir().join(format!("mio-custom-ws-{}", Uuid::new_v4()));
    fs::create_dir_all(&custom_ws_dir).expect("mkdir custom ws");
    let ws = kernel.workspaces().create("CustomWS", &custom_ws_dir.to_string_lossy()).unwrap();
    for (pid, pname) in [("p-ws", "WS Preset"), ("p-sess", "Sess Preset")] {
        db.upsert_preset(&mio_model::TavernPreset {
            id: pid.into(), name: pname.into(), squash_system_messages: false, entries: Vec::new(),
        }).unwrap();
    }
    db.put_workspace_config(&ws.id, &json!({ "presetId": "p-ws", "compressRatio": 1 })).unwrap().unwrap();
    let sid = "sess-bound-ws";
    let bound_cwd = custom_ws_dir.to_string_lossy().to_string();
    db.upsert_session(&ChatSession {
        id: sid.into(), assistant_id: String::new(), title: "bound".into(),
        created_at: 1_700_000_000_000, updated_at: 1_700_000_000_000, pinned: false,
        model_id: None, parent_session_id: None, origin_message_id: None,
        session_type: SessionType::Main, depth: 0, dispatched_by_automation: false,
        config: Some(json!({
            "workspaceId": ws.id, "workspaceCwd": bound_cwd, "workspaceBindingId": "bind-42",
            "presetId": "p-sess", "compressRatio": 5
        })),
    }).unwrap();
    let ctx = ToolCallContext {
        session_id: sid.into(), call_id: "call-ws".into(), workspace_root: custom_ws_dir.clone(),
        workspace_id: Some(ws.id.clone()), cancel: CancellationToken::new(), ..ToolCallContext::default()
    };

    // 1. Partial null patch reverts compressRatio to workspace default (1) and preserves binding
    let null_res = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "session_config", "fields": { "compressRatio": null } })).await;
    assert!(!null_res.is_error, "null patch failed: {}", null_res.text);
    let after_null = db.get_session_config(sid).unwrap().unwrap();
    assert_eq!(after_null["compressRatio"], json!(1));
    assert_eq!(after_null["presetId"], json!("p-sess"));
    assert_eq!(after_null["workspaceId"], json!(ws.id));
    assert_eq!(after_null["workspaceCwd"], json!(bound_cwd));
    assert_eq!(after_null["workspaceBindingId"], json!("bind-42"));

    // 2. reset=true re-materializes workspace defaults without wiping binding or session cols
    let reset_res = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "session_config", "reset": true })).await;
    assert!(!reset_res.is_error, "reset failed: {}", reset_res.text);
    let after_reset = db.get_session_config(sid).unwrap().unwrap();
    assert_eq!(after_reset["presetId"], json!("p-ws"));
    assert_eq!(after_reset["compressRatio"], json!(1));
    assert_eq!(after_reset["workspaceId"], json!(ws.id));
    assert_eq!(after_reset["workspaceCwd"], json!(bound_cwd));
    assert_eq!(after_reset["workspaceBindingId"], json!("bind-42"));
    let reloaded = db.get_session(sid).unwrap().unwrap().config.unwrap();
    assert_eq!(reloaded["workspaceCwd"], json!(bound_cwd));
    assert_eq!(reloaded["workspaceBindingId"], json!("bind-42"));

    // 3. reset=true + fields applies fields on top of reset snapshot
    let reset_plus = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "session_config", "reset": true, "fields": { "compressRatio": 3 } })).await;
    assert!(!reset_plus.is_error, "reset+fields failed: {}", reset_plus.text);
    let after_plus = db.get_session_config(sid).unwrap().unwrap();
    assert_eq!(after_plus["presetId"], json!("p-ws"));
    assert_eq!(after_plus["compressRatio"], json!(3));
    assert_eq!(after_plus["workspaceId"], json!(ws.id));

    // 4. Non-existent session id fails on both get and patch
    let missing_ctx = ToolCallContext { session_id: "sess-missing-404".into(), ..ctx };
    let miss_get = call_tool(&kernel, &missing_ctx, "config_get", json!({ "domain": "session_config" })).await;
    assert!(miss_get.is_error && miss_get.text.contains("不存在"), "{}", miss_get.text);
    let miss_patch = call_tool(&kernel, &missing_ctx, "config_patch", json!({ "domain": "session_config", "fields": { "regexEnabled": false } })).await;
    assert!(miss_patch.is_error && miss_patch.text.contains("不存在"), "{}", miss_patch.text);

    let _ = fs::remove_dir_all(&dir);
    let _ = fs::remove_dir_all(&custom_ws_dir);
}

#[tokio::test]
async fn workspace_config_domain_crud_security_and_invalidations() {
    let (dir, db, kernel, _ctx) = setup_kernel("ws-domain");
    let custom_ws_dir = std::env::temp_dir().join(format!("mio-ws-domain-{}", Uuid::new_v4()));
    fs::create_dir_all(&custom_ws_dir).expect("mkdir ws");
    let ws = kernel.workspaces().create("DomainWS", &custom_ws_dir.to_string_lossy()).unwrap();
    let ctx = ToolCallContext {
        session_id: "sess-ws-domain".into(), call_id: "call-ws-domain".into(),
        workspace_root: custom_ws_dir.clone(), workspace_id: Some(ws.id.clone()),
        cancel: CancellationToken::new(), ..ToolCallContext::default()
    };
    let mut rx = kernel.subscribe_events();

    for n in ["config_schema", "config_get", "config_create", "config_patch", "config_delete"] {
        assert!(kernel.tools().get(n).is_some(), "missing tool {n}");
    }
    let schema = call_tool(&kernel, &ctx, "config_schema", json!({ "domain": "workspace_config" })).await;
    assert!(!schema.is_error && schema.text.contains("workspace_config"), "{}", schema.text);

    // Cross-workspace, missing ws, and security key guards
    let xws = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "workspace_config", "id": "other-ws", "fields": { "regexEnabled": false } })).await;
    assert!(xws.is_error && xws.text.contains("安全拦截"), "{}", xws.text);
    let missing_ctx = ToolCallContext { workspace_id: Some("no-such-ws".into()), ..ctx.clone() };
    let miss_ws = call_tool(&kernel, &missing_ctx, "config_get", json!({ "domain": "workspace_config", "id": "no-such-ws" })).await;
    assert!(miss_ws.is_error && miss_ws.text.contains("不存在"), "{}", miss_ws.text);
    let unbound_ctx = ToolCallContext { workspace_id: None, ..ctx.clone() };
    let no_ws = call_tool(&kernel, &unbound_ctx, "config_get", json!({ "domain": "workspace_config" })).await;
    assert!(no_ws.is_error && no_ws.text.contains("workspace_config 需要指定工作区"), "{}", no_ws.text);
    let unbound_patch = call_tool(
        &kernel,
        &unbound_ctx,
        "config_patch",
        json!({ "domain": "workspace_config", "id": ws.id, "fields": { "regexEnabled": false } }),
    )
    .await;
    assert!(
        unbound_patch.is_error && unbound_patch.text.contains("安全拦截"),
        "unbound session must be blocked from patching arbitrary workspace_config: {}",
        unbound_patch.text
    );
    assert!(
        db.get_workspace_config(&ws.id).unwrap().overrides.get("regexEnabled").is_none(),
        "blocked unbound patch must leave workspace_config unchanged"
    );
    for sec in ["localTools", "sandboxMode"] {
        let blk = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "workspace_config", "fields": { sec: "evil" } })).await;
        assert!(blk.is_error && blk.text.contains("安全拦截"), "sec={sec}: {}", blk.text);
    }

    // Patch fields (including compressRatio: 1) emits WORKSPACE + CONFIG invalidations
    let patched = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "workspace_config", "fields": { "compressRatio": 1, "regexEnabled": false } })).await;
    assert!(!patched.is_error, "ws patch failed: {}", patched.text);
    let evs = collect_invalidations(&mut rx);
    assert!(evs.contains(&(mio_model::invalidate_scopes::WORKSPACE.into(), Some(ws.id.clone()))), "{evs:?}");
    assert!(evs.contains(&(mio_model::invalidate_scopes::CONFIG.into(), None)), "{evs:?}");

    let got = call_tool(&kernel, &ctx, "config_get", json!({ "domain": "workspace_config" })).await;
    assert!(!got.is_error, "ws get failed: {}", got.text);
    let got_json: Value = serde_json::from_str(&got.text).unwrap();
    assert_eq!(got_json["overrides"]["compressRatio"], json!(1));
    assert_eq!(got_json["effective"]["workspaceId"], json!(ws.id));
    assert_eq!(got_json["effective"]["regexEnabled"], json!(false));

    // null clears single workspace override; reset clears all and emits WORKSPACE + CONFIG
    let clear_one = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "workspace_config", "fields": { "regexEnabled": null } })).await;
    assert!(!clear_one.is_error, "ws null clear failed: {}", clear_one.text);
    assert!(db.get_workspace_config(&ws.id).unwrap().overrides.get("regexEnabled").is_none());
    let _ = collect_invalidations(&mut rx);
    let reset = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "workspace_config", "reset": true })).await;
    assert!(!reset.is_error, "ws reset failed: {}", reset.text);
    let evs_reset = collect_invalidations(&mut rx);
    assert!(evs_reset.contains(&(mio_model::invalidate_scopes::WORKSPACE.into(), Some(ws.id.clone()))), "{evs_reset:?}");
    assert!(evs_reset.contains(&(mio_model::invalidate_scopes::CONFIG.into(), None)), "{evs_reset:?}");
    assert_eq!(db.get_workspace_config(&ws.id).unwrap().overrides, json!({}));

    let _ = fs::remove_dir_all(&dir);
    let _ = fs::remove_dir_all(&custom_ws_dir);
}

#[tokio::test]
async fn assistant_owned_regex_group_lifecycle_and_aligned_invalidations() {
    let (dir, db, kernel, ctx) = setup_kernel("rx-group-life");
    let mut rx = kernel.subscribe_events();
    assert!(!call_tool(&kernel, &ctx, "config_create", json!({ "domain": "assistant", "fields": { "id": "ast-rx-1", "name": "RxOwner" } })).await.is_error);
    assert!(!call_tool(&kernel, &ctx, "config_create", json!({ "domain": "regex_group", "fields": { "name": "OwnerGrp", "ownerAssistantId": "ast-rx-1" } })).await.is_error);
    let gid = db.list_all_regex_groups().unwrap().into_iter().find(|g| g.owner_assistant_id.as_deref() == Some("ast-rx-1")).unwrap().id;
    assert!(db.list_regex_groups().unwrap().into_iter().all(|g| g.id != gid));
    assert!(!call_tool(&kernel, &ctx, "config_create", json!({ "domain": "regex", "fields": { "name": "ScopedRx", "findRegex": "abc", "ownerAssistantId": "ast-rx-1", "placement": ["AI_OUTPUT"] } })).await.is_error);

    let grp_list: Value = serde_json::from_str(&call_tool(&kernel, &ctx, "config_get", json!({ "domain": "regex_group" })).await.text).unwrap();
    assert!(grp_list.as_array().unwrap().iter().any(|g| g["id"] == gid));
    let grp_one = call_tool(&kernel, &ctx, "config_get", json!({ "domain": "regex_group", "id": gid })).await;
    assert!(!grp_one.is_error && grp_one.text.contains("OwnerGrp"), "{}", grp_one.text);
    let rx_all: Value = serde_json::from_str(&call_tool(&kernel, &ctx, "config_get", json!({ "domain": "regex" })).await.text).unwrap();
    assert!(rx_all["groups"].as_array().unwrap().iter().any(|g| g["id"] == gid));
    assert!(rx_all["scopedScripts"].as_array().unwrap().iter().any(|s| s["name"] == "ScopedRx"));

    let blank_ren = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "regex_group", "id": gid, "fields": { "name": "   " } })).await;
    assert!(blank_ren.is_error, "blank rename must fail: {}", blank_ren.text);
    let ren = call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "regex_group", "id": gid, "fields": { "name": "Renamed" } })).await;
    assert!(!ren.is_error, "{}", ren.text);
    assert_eq!(db.get_regex_group(&gid).unwrap().unwrap().name, "Renamed");
    let del = call_tool(&kernel, &ctx, "config_delete", json!({ "domain": "regex_group", "id": gid })).await;
    assert!(!del.is_error, "{}", del.text);
    assert!(db.get_regex_group(&gid).unwrap().is_none());

    let _ = collect_invalidations(&mut rx);
    assert!(!call_tool(&kernel, &ctx, "config_patch", json!({ "domain": "global_config", "fields": { "compressRatio": 1 } })).await.is_error);
    let gc_evs = collect_invalidations(&mut rx);
    assert!(gc_evs.contains(&(mio_model::invalidate_scopes::CONFIG.into(), None)), "{gc_evs:?}");
    assert!(gc_evs.contains(&(mio_model::invalidate_scopes::SESSIONS.into(), None)), "{gc_evs:?}");

    assert!(!call_tool(&kernel, &ctx, "config_create", json!({ "domain": "provider", "fields": { "id": "p-inv", "name": "PInv", "type": "OpenAI" } })).await.is_error);
    let _ = collect_invalidations(&mut rx);
    assert!(!call_tool(&kernel, &ctx, "config_delete", json!({ "domain": "provider", "id": "p-inv" })).await.is_error);
    let p_evs = collect_invalidations(&mut rx);
    assert!(p_evs.contains(&(mio_model::invalidate_scopes::PROVIDERS.into(), Some("p-inv".into()))), "{p_evs:?}");
    assert!(p_evs.contains(&(mio_model::invalidate_scopes::MODELS.into(), None)), "{p_evs:?}");

    let _ = collect_invalidations(&mut rx);
    assert!(!call_tool(&kernel, &ctx, "config_delete", json!({ "domain": "assistant", "id": "ast-rx-1" })).await.is_error);
    let a_evs = collect_invalidations(&mut rx);
    assert!(a_evs.contains(&(mio_model::invalidate_scopes::ASSISTANTS.into(), Some("ast-rx-1".into()))), "{a_evs:?}");
    assert!(a_evs.contains(&(mio_model::invalidate_scopes::SESSIONS.into(), None)), "{a_evs:?}");
    assert!(a_evs.contains(&(mio_model::invalidate_scopes::REGEX.into(), None)), "{a_evs:?}");

    let _ = fs::remove_dir_all(&dir);
}
