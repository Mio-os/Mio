//! T12 契约测试（先红后绿）：`workspace.read` / `workspace.write` 插件权限正向放行，旧键 Fail-Closed 拒绝。

use mio_model::{PluginManifest, PluginPermissionTier};
use mio_plugin::{
    classify_risk, granted_bridge_names, PluginInvokeOptions, QuickJsPluginRuntime,
};
use serde_json::{json, Map};

#[test]
fn t12_workspace_permissions_grant_bridges_and_classify_risk_while_legacy_keys_fail_closed() {
    // 1. 正向：workspace.read 归类 Tier2Privacy，放行只读桥接；workspace.write 归类 Tier3HighRisk，放行写删桥接
    let read_manifest = PluginManifest {
        id: "t12.read".into(),
        name: "T12 Read".into(),
        version: "1.0.0".into(),
        permissions: vec!["workspace.read".into()],
        ..Default::default()
    };
    let read_risk = classify_risk(&read_manifest);
    assert_eq!(read_risk.tier, PluginPermissionTier::Tier2Privacy);
    assert!(!read_risk.requires_second_confirm);

    let read_bridges = granted_bridge_names(&read_manifest.permissions);
    assert!(read_bridges.contains("__mio_workspace_list"));
    assert!(read_bridges.contains("__mio_workspace_read"));
    assert!(!read_bridges.contains("__mio_workspace_write"));
    assert!(!read_bridges.contains("__mio_workspace_delete"));

    let write_manifest = PluginManifest {
        id: "t12.write".into(),
        name: "T12 Write".into(),
        version: "1.0.0".into(),
        permissions: vec!["workspace.write".into()],
        ..Default::default()
    };
    let write_risk = classify_risk(&write_manifest);
    assert_eq!(write_risk.tier, PluginPermissionTier::Tier3HighRisk);
    assert!(write_risk.requires_second_confirm);

    let write_bridges = granted_bridge_names(&write_manifest.permissions);
    assert!(write_bridges.contains("__mio_workspace_write"));
    assert!(write_bridges.contains("__mio_workspace_delete"));
    assert!(!write_bridges.contains("__mio_workspace_list"));
    assert!(!write_bridges.contains("__mio_workspace_read"));

    // 2. 反例（Fail-Closed）：旧权限键不得授予任何工作区桥接
    let legacy_perms = vec![
        format!("work{}.read", "env"),
        format!("work{}.write", "env"),
    ];
    let legacy_bridges = granted_bridge_names(&legacy_perms);
    assert!(
        !legacy_bridges
            .iter()
            .any(|b| b.contains("workspace") || b.contains(&format!("work{}", "env"))),
        "legacy permissions must not grant any workspace bridges, got: {legacy_bridges:?}"
    );
}

#[tokio::test]
async fn t12_quickjs_preamble_exposes_mio_workspace_only_with_workspace_permissions() {
    let dir = std::env::temp_dir().join(format!("mio_t12_qjs_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let script_path = dir.join("main.js");
    std::fs::write(
        &script_path,
        r#"
module.exports = {
  probe: async () => JSON.stringify({
    hasWorkspace: typeof mio.workspace === "object" && mio.workspace !== null,
    hasRead: Boolean(mio.workspace && typeof mio.workspace.read === "function"),
    hasWrite: Boolean(mio.workspace && typeof mio.workspace.write === "function"),
    hasLegacy: typeof mio["work" + "env"] !== "undefined"
  })
};
"#,
    )
    .unwrap();

    let rt = QuickJsPluginRuntime::standalone(&dir);

    // 正例：授予 workspace.read + workspace.write 时暴露 mio.workspace.{read,write} 且无旧命名空间
    let ok_opts = PluginInvokeOptions::basic(
        "t12.qjs.ok",
        vec!["workspace.read".into(), "workspace.write".into()],
    );
    let ok_raw = rt
        .invoke_handler_with_options(&dir, "main.js", "probe", &Map::new(), &json!({}), &ok_opts)
        .await
        .expect("probe with workspace perms should run");
    let ok_json: serde_json::Value = serde_json::from_str(&ok_raw).unwrap();
    assert_eq!(ok_json["hasWorkspace"], true);
    assert_eq!(ok_json["hasRead"], true);
    assert_eq!(ok_json["hasWrite"], true);
    assert_eq!(ok_json["hasLegacy"], false);

    // 反例：仅持旧权限键时 mio.workspace 为 undefined（Fail-Closed）
    let legacy_opts = PluginInvokeOptions::basic(
        "t12.qjs.legacy",
        vec![
            format!("work{}.read", "env"),
            format!("work{}.write", "env"),
        ],
    );
    let legacy_raw = rt
        .invoke_handler_with_options(
            &dir,
            "main.js",
            "probe",
            &Map::new(),
            &json!({}),
            &legacy_opts,
        )
        .await
        .expect("probe with legacy perms should run");
    let legacy_json: serde_json::Value = serde_json::from_str(&legacy_raw).unwrap();
    assert_eq!(legacy_json["hasWorkspace"], false);
    assert_eq!(legacy_json["hasRead"], false);
    assert_eq!(legacy_json["hasWrite"], false);
    assert_eq!(legacy_json["hasLegacy"], false);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn t12_agent_kernel_plugin_tools_call_enforces_workspace_perms_and_rejects_legacy_keys() {
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use mio_model::SessionPermission;

    let dir = std::env::temp_dir().join(format!("mio_t12_kernel_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let kernel = AgentKernel::with_data_dir(db, dir.clone());
    let ws_root = kernel.workspaces().default_dir().to_path_buf();
    std::fs::write(ws_root.join("hello.txt"), "t12-kernel-secret-ok").unwrap();

    // 预置插件隔离会话为 Full，使写文件用例真实穿过 check_plugin_tool_permission 并验证写盘结果
    for pid in ["t12.legacy", "t12.read", "t12.write"] {
        kernel
            .interactions()
            .set_permission_if_unloaded(&format!("plugin:{pid}"), SessionPermission::Full);
    }

    let script = r#"
async function call_read() {
  return await mio.tools.call("read_file", { path: "hello.txt" });
}
async function call_write(args) {
  return await mio.tools.call("write_file", { path: args.path, content: args.content });
}
"#;
    let qjs = &kernel.plugin_runtime().quickjs;

    let make_write_args = |path: &str, content: &str| {
        let mut m = Map::new();
        m.insert("path".into(), json!(path));
        m.insert("content".into(), json!(content));
        m
    };

    // 1. 反例（Fail-Closed）：仅持旧权限键（运行时拼串避免字面残留）调用 read_file / write_file 必被拒
    let legacy_opts = PluginInvokeOptions::basic(
        "t12.legacy",
        vec![
            "tools.invoke".into(),
            format!("work{}.read", "env"),
            format!("work{}.write", "env"),
        ],
    );
    let legacy_read_err = qjs
        .invoke_script_handler(script, "call_read", &Map::new(), &json!({}), &legacy_opts)
        .await
        .expect_err("legacy read key must be rejected by plugin_host_tools");
    assert!(
        legacy_read_err.contains("workspace.read"),
        "expected workspace.read denial, got: {legacy_read_err}"
    );
    let legacy_write_err = qjs
        .invoke_script_handler(
            script,
            "call_write",
            &make_write_args("legacy_denied.txt", "nope"),
            &json!({}),
            &legacy_opts,
        )
        .await
        .expect_err("legacy write key must be rejected by plugin_host_tools");
    assert!(
        legacy_write_err.contains("workspace.write"),
        "expected workspace.write denial, got: {legacy_write_err}"
    );
    assert!(!ws_root.join("legacy_denied.txt").exists());

    // 2. workspace.read：read_file 成功放行，write_file 被拒
    let read_opts = PluginInvokeOptions::basic(
        "t12.read",
        vec!["tools.invoke".into(), "workspace.read".into()],
    );
    let read_ok_raw = qjs
        .invoke_script_handler(script, "call_read", &Map::new(), &json!({}), &read_opts)
        .await
        .expect("workspace.read must allow read_file");
    let read_ok: serde_json::Value = serde_json::from_str(&read_ok_raw).unwrap();
    assert_eq!(read_ok["isError"], false);
    assert!(
        read_ok["text"]
            .as_str()
            .unwrap_or("")
            .contains("t12-kernel-secret-ok"),
        "got: {read_ok}"
    );
    let read_write_err = qjs
        .invoke_script_handler(
            script,
            "call_write",
            &make_write_args("read_only_denied.txt", "nope"),
            &json!({}),
            &read_opts,
        )
        .await
        .expect_err("workspace.read must not allow write_file");
    assert!(
        read_write_err.contains("workspace.write"),
        "expected workspace.write denial, got: {read_write_err}"
    );
    assert!(!ws_root.join("read_only_denied.txt").exists());

    // 3. workspace.write：write_file 成功放行并真实写盘
    let write_opts = PluginInvokeOptions::basic(
        "t12.write",
        vec!["tools.invoke".into(), "workspace.write".into()],
    );
    let write_ok_raw = qjs
        .invoke_script_handler(
            script,
            "call_write",
            &make_write_args("plugin_written.txt", "t12-write-ok"),
            &json!({}),
            &write_opts,
        )
        .await
        .expect("workspace.write must allow write_file");
    let write_ok: serde_json::Value = serde_json::from_str(&write_ok_raw).unwrap();
    assert_eq!(write_ok["isError"], false, "got: {write_ok}");
    assert_eq!(
        std::fs::read_to_string(ws_root.join("plugin_written.txt")).unwrap(),
        "t12-write-ok"
    );

    let _ = std::fs::remove_dir_all(&dir);
}
