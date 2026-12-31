//! 插件清单校验、三档安装围栏（常规/隐私/高敏二次确认）、内嵌常驻 QuickJS 沙箱、托管 WebSocket 与统一信号灯守护。

pub mod agent_plugin;
pub mod code_mode;
pub mod daemon;
pub mod host_bridge;
mod kv_store;
pub mod manifest;
pub mod preamble;
pub mod quickjs_engine;
mod quickjs_helpers;
mod ssrf;
pub mod store;
mod store_fs;
pub mod web_polyfills;
pub mod ws_bridge;
pub mod ws_hub;

pub use agent_plugin::{
    normalize_extracted_plugin_dir, read_agent_plugin_from_dir, read_extension_permissions,
};
pub use code_mode::{
    run_code_mode_script, CodeModeOutput, CodeModeToolInvoker, CODE_MODE_DEFAULT_TIMEOUT_MS,
    CODE_MODE_MAX_TIMEOUT_MS,
};

pub use daemon::{
    matches_signal_pattern, plugin_can_receive_signal, PluginDaemonRunner, PluginRuntimeSpec,
    PluginSignalEvent, MAX_CUSTOM_EVENT_DEPTH,
};
pub use host_bridge::{
    granted_bridge_names, has_permission, validate_url_permission, PluginHostDispatcher,
    PluginHttpBodyMedia, PluginHttpClient, PluginHttpRequest, PluginHttpResponse, PluginKvStore,
    StandalonePluginDispatcher,
};
pub use preamble::MIO_JS_PREAMBLE;
pub use web_polyfills::WEB_API_POLYFILLS;
pub use manifest::{classify_risk, validate_manifest};
pub use quickjs_engine::{
    PluginInvokeOptions, QuickJsPluginRuntime, DEFAULT_MEMORY_LIMIT_BYTES,
    DEFAULT_STACK_LIMIT_BYTES, DEFAULT_TIMEOUT_MS, MAX_TIMEOUT_MS,
};
pub use store::{PluginStore, PLUGIN_UI_DISABLED_PREFIX};
pub use ws_bridge::ws_exchange;
pub use ws_hub::{
    PluginWebSocketHub, PluginWsConnectRequest, PluginWsEvent, PluginWsStatus,
    MAX_CONNECTIONS_PER_PLUGIN,
};

pub const CRATE_NAME: &str = "mio-plugin";

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{PluginManifest, PluginPermissionTier, PluginToolSpec};
    use serde_json::{json, Map};
    use std::collections::HashSet;
    use std::io::{Cursor, Write};
    use zip::write::SimpleFileOptions;
    use zip::ZipWriter;

    fn make_plugin_zip(manifest: &PluginManifest, script: &str) -> Vec<u8> {
        let mut buf = Cursor::new(Vec::new());
        {
            let mut zip = ZipWriter::new(&mut buf);
            let opts = SimpleFileOptions::default();
            let plugin_json = json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": manifest.name,
                "version": manifest.version,
                "description": manifest.description,
            });
            zip.start_file("plugin.json", opts).unwrap();
            zip.write_all(&serde_json::to_vec_pretty(&plugin_json).unwrap())
                .unwrap();

            let ext_json = json!({
                "id": manifest.id,
                "entry": "main.js",
                "permissions": manifest.permissions,
                "tools": manifest.tools,
                "hooks": manifest.hooks,
                "settings": manifest.settings,
                "runtime": manifest.runtime,
                "ui": manifest.ui,
            });
            zip.start_file("com.mine.mio/extension.json", opts).unwrap();
            zip.write_all(&serde_json::to_vec_pretty(&ext_json).unwrap())
                .unwrap();
            zip.start_file("com.mine.mio/main.js", opts).unwrap();
            zip.write_all(script.as_bytes()).unwrap();
            zip.finish().unwrap();
        }
        buf.into_inner()
    }

    #[tokio::test]
    async fn three_tier_fence_blocks_unconfirmed_high_risk_and_quickjs_executes_tool() {
        let dir = std::env::temp_dir().join(format!("mio_plugin_test_{}", uuid::Uuid::new_v4()));
        let store = PluginStore::open(&dir);

        let manifest = PluginManifest {
            id: "demo.math".into(),
            name: "Demo Math".into(),
            version: "1.0.0".into(),
            description: "Adds two numbers".into(),
            entry: "main.js".into(),
            permissions: vec!["providers.read".into()], // 触发 JVM 标准三级高敏围栏
            tools: vec![PluginToolSpec {
                name: "demo_add".into(),
                description: "Add a + b".into(),
                input_schema: json!({"type": "object"}),
                handler: "add".into(),
                ..Default::default()
            }],
            ..Default::default()
        };
        let js = r#"module.exports = { add: (args) => `sum=${Number(args.a) + Number(args.b)}` };"#;
        let zip_bytes = make_plugin_zip(&manifest, js);

        // 1. 预检返回 Tier3HighRisk
        let staged = store.stage_zip(&zip_bytes).unwrap();
        let risk = staged.risk.as_ref().expect("risk report present");
        assert_eq!(risk.tier, PluginPermissionTier::Tier3HighRisk);
        assert!(risk.requires_second_confirm);

        // 2. 未二次确认（Some(false) 与省略 None）都必须拦截
        let rejected = store.install_from_staging(
            std::path::Path::new(&staged.staging_path),
            Some(false),
            &HashSet::new(),
            false,
        );
        assert!(rejected.is_err());
        let rejected_none = store.install_from_staging(
            std::path::Path::new(&staged.staging_path),
            None,
            &HashSet::new(),
            false,
        );
        assert!(rejected_none.is_err());

        // 3. 显式确认后安装成功
        let installed = store
            .install_from_staging(
                std::path::Path::new(&staged.staging_path),
                Some(true),
                &HashSet::new(),
                true,
            )
            .unwrap();
        assert_eq!(store.list().len(), 1);

        // 4. 在内嵌常驻 QuickJS 沙箱中执行插件工具（零外部 Node 依赖）
        let runtime = QuickJsPluginRuntime::standalone(&dir);
        let mut args = Map::new();
        args.insert("a".into(), json!(19));
        args.insert("b".into(), json!(23));
        let m = installed.manifest.as_ref().expect("manifest present");
        let opts = PluginInvokeOptions::basic(&m.id, m.permissions.clone());
        let out = runtime
            .invoke_handler_with_options(
                std::path::Path::new(&installed.dir_path),
                "com.mine.mio/main.js",
                "add",
                &args,
                &json!({}),
                &opts,
            )
            .await
            .expect("quickjs runtime should execute demo.math");
        assert_eq!(out, "sum=42");

        // 5. 纯开放标准社区 Agent Plugin（无 com.mine.mio / 无 JS，仅 plugin.json + skills/ + mcp.json）可免 JS 直接安装
        let mut comm_buf = Cursor::new(Vec::new());
        {
            let mut zip = ZipWriter::new(&mut comm_buf);
            let opts = SimpleFileOptions::default();
            zip.start_file("my-community-pkg/plugin.json", opts).unwrap();
            zip.write_all(
                serde_json::to_vec_pretty(&json!({
                    "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                    "name": "community-docs-kit",
                    "version": "1.2.0",
                    "description": "Pure Agent Plugin 1.0.0 with skills and remote MCP"
                }))
                .unwrap()
                .as_slice(),
            )
            .unwrap();
            zip.start_file("my-community-pkg/skills/api_guide/SKILL.md", opts)
                .unwrap();
            zip.write_all(b"---\nname: api_guide\ndescription: API guide\n---\nUse v1 API.")
                .unwrap();
            zip.start_file("my-community-pkg/mcp.json", opts).unwrap();
            zip.write_all(
                serde_json::to_vec_pretty(&json!({
                    "mcpServers": {
                        "docs": { "url": "https://docs.example.com/mcp", "transport": "http" }
                    }
                }))
                .unwrap()
                .as_slice(),
            )
            .unwrap();
            zip.finish().unwrap();
        }
        let comm_staged = store.stage_zip(&comm_buf.into_inner()).unwrap();
        let comm_manifest = comm_staged.manifest.as_ref().unwrap();
        assert_eq!(comm_manifest.id, "community-docs-kit");
        assert!(!comm_manifest.has_mio_extension);
        assert!(comm_manifest.entry.is_empty());
        assert_eq!(comm_manifest.mcp_servers.len(), 1);
        assert_eq!(comm_staged.skill_names, vec!["api_guide".to_string()]);
        assert_eq!(
            comm_staged.risk.as_ref().unwrap().tier,
            PluginPermissionTier::Tier2Privacy
        );
        let comm_installed = store
            .install_from_staging(
                std::path::Path::new(&comm_staged.staging_path),
                None,
                &HashSet::new(),
                true,
            )
            .unwrap();
        assert_eq!(comm_installed.manifest.as_ref().unwrap().id, "community-docs-kit");
        assert_eq!(store.enabled_plugin_mcp_servers().len(), 1);
        assert_eq!(store.enabled_plugin_skill_dirs().len(), 1);

        // 6. 旧版 manifest.json 包必须被彻底拒绝（零旧格式兼容）
        let mut legacy_buf = Cursor::new(Vec::new());
        {
            let mut zip = ZipWriter::new(&mut legacy_buf);
            let opts = SimpleFileOptions::default();
            zip.start_file("manifest.json", opts).unwrap();
            zip.write_all(br#"{"id":"old_pkg","name":"Old","version":"1.0.0"}"#)
                .unwrap();
            zip.finish().unwrap();
        }
        let legacy_err = store
            .stage_zip(&legacy_buf.into_inner())
            .expect_err("legacy manifest.json must be rejected");
        assert!(
            legacy_err.contains("Agent Plugins 1.0.0") || legacy_err.contains("manifest.json"),
            "unexpected err: {legacy_err}"
        );

        // 7. 卸载彻底清理
        assert!(store.uninstall("demo.math").unwrap());
        assert!(store.uninstall("community-docs-kit").unwrap());
        assert!(store.list().is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn quickjs_resident_sandbox_enforces_timeout_oom_permissions_and_promise_all() {
        let dir = std::env::temp_dir().join(format!("mio_qjs_test_{}", uuid::Uuid::new_v4()));
        let dispatcher = std::sync::Arc::new(StandalonePluginDispatcher::open(&dir));
        let mut cfg = std::collections::BTreeMap::new();
        cfg.insert("greeting".into(), "你好Mio".into());
        dispatcher.set_config("p1", cfg);

        let rt = QuickJsPluginRuntime::new(dispatcher.clone()).with_memory_limit(8 * 1024 * 1024);

        // 1. 常驻热上下文 + 异步 mio.config/kv + Promise.all 真并发 + 未授权 API 为 undefined
        let script = r#"
let counter = 0;
async function run_ok(args) {
  counter += 1;
  const [g, all] = await Promise.all([mio.config.get("greeting"), mio.config.all()]);
  await mio.kv.setJson("last", { counter, who: args.who });
  const saved = await mio.kv.getJson("last", null);
  return {
    greeting: g,
    hasConfig: all.greeting === g,
    counter: saved.counter,
    who: saved.who,
    httpType: typeof mio.http,
    sessionsType: typeof mio.sessions,
  };
}
function hang() { while (true) {} }
function oom() {
  const arr = [];
  for (let i = 0; i < 1000000; i++) arr.push("x".repeat(4096));
  return arr.length;
}
"#;
        let opts = PluginInvokeOptions::basic("p1", vec![]);
        let mut args = Map::new();
        args.insert("who".into(), json!("alice"));
        let r1 = rt
            .invoke_script_handler(script, "run_ok", &args, &json!({}), &opts)
            .await
            .expect("first quickjs call");
        let v1: serde_json::Value = serde_json::from_str(&r1).unwrap();
        assert_eq!(v1["greeting"], "你好Mio");
        assert_eq!(v1["counter"], 1);
        assert_eq!(v1["httpType"], "undefined");
        assert_eq!(v1["sessionsType"], "undefined");

        // 第二次调用命中常驻 Isolate（counter 递增为 2，证明无冷启）
        let r2 = rt
            .invoke_script_handler(script, "run_ok", &args, &json!({}), &opts)
            .await
            .expect("warm resident call");
        let v2: serde_json::Value = serde_json::from_str(&r2).unwrap();
        assert_eq!(v2["counter"], 2);

        // 2. 死循环必须在短超时内被中断，且驱逐后下次调用自动干净重建
        let mut short_opts = opts.clone();
        short_opts.timeout_ms = 150;
        let err_hang = rt
            .invoke_script_handler(script, "hang", &Map::new(), &json!({}), &short_opts)
            .await
            .expect_err("infinite loop must time out");
        assert!(err_hang.contains("超时") || err_hang.to_ascii_lowercase().contains("interrupt"), "got: {err_hang}");

        // 3. OOM 分配炸弹被 8 MiB 硬上限拦下而不拖垮宿主进程
        let err_oom = rt
            .invoke_script_handler(script, "oom", &Map::new(), &json!({}), &opts)
            .await
            .expect_err("oom must fail safely");
        assert!(!err_oom.is_empty());

        // 4. 恢复正常调用（自动新建干净 Isolate）
        let r3 = rt
            .invoke_script_handler(script, "run_ok", &args, &json!({}), &opts)
            .await
            .expect("recover after oom/timeout");
        let v3: serde_json::Value = serde_json::from_str(&r3).unwrap();
        assert_eq!(v3["counter"], 1);

        // 5. 细粒度域名白名单校验
        let scoped = vec!["http:api.telegram.org".to_string(), "http:*.qq.com".to_string()];
        assert!(validate_url_permission(&scoped, "http", "https://api.telegram.org/bot1/getMe", &["http", "https"]).is_ok());
        assert!(validate_url_permission(&scoped, "http", "https://api.sgroup.qq.com/gateway", &["http", "https"]).is_ok());
        assert!(validate_url_permission(&scoped, "http", "https://evil.example.com/steal", &["http", "https"]).is_err());

        // 6. 隐私隔离与 custom.* 防环校验
        let sig_other = PluginSignalEvent {
            seq: 1,
            timestamp: 1,
            event: "output.ready".into(),
            target_plugin_id: None,
            initiated_by_plugin_id: Some("other".into()),
            depth: 0,
            payload: json!({}),
        };
        assert!(!plugin_can_receive_signal("p1", &["runtime".into()], &["output.ready".into()], &sig_other));
        assert!(plugin_can_receive_signal("p1", &["runtime".into(), "messages.read".into()], &["output.ready".into()], &sig_other));
        let sig_deep = PluginSignalEvent {
            seq: 2,
            timestamp: 2,
            event: "custom.loop".into(),
            target_plugin_id: None,
            initiated_by_plugin_id: None,
            depth: MAX_CUSTOM_EVENT_DEPTH + 1,
            payload: json!({}),
        };
        assert!(!plugin_can_receive_signal("p1", &["runtime".into()], &["custom.*".into()], &sig_deep));

        let _ = std::fs::remove_dir_all(&dir);
    }
}
