//! 插件清单校验、三档安装围栏（常规/隐私/高敏二次确认）、内嵌常驻 QuickJS 沙箱、托管 WebSocket 与统一信号灯守护。

pub mod daemon;
pub mod host_bridge;
pub mod manifest;
pub mod preamble;
pub mod quickjs_engine;
pub mod sandbox;
pub mod store;
pub mod ws_bridge;
pub mod ws_hub;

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
pub use manifest::{classify_risk, validate_manifest};
pub use quickjs_engine::{
    PluginInvokeOptions, QuickJsPluginRuntime, DEFAULT_MEMORY_LIMIT_BYTES,
    DEFAULT_STACK_LIMIT_BYTES, DEFAULT_TIMEOUT_MS, MAX_TIMEOUT_MS,
};
pub use sandbox::{NodeJsSandbox, PluginToolAdapter};
pub use store::PluginStore;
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
            zip.start_file("manifest.json", opts).unwrap();
            zip.write_all(&serde_json::to_vec_pretty(manifest).unwrap())
                .unwrap();
            zip.start_file(&manifest.entry, opts).unwrap();
            zip.write_all(script.as_bytes()).unwrap();
            zip.finish().unwrap();
        }
        buf.into_inner()
    }

    #[tokio::test]
    async fn three_tier_fence_blocks_unconfirmed_high_risk_and_node_sandbox_executes_tool() {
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

        // 4. 在真实 Node --permission 沙箱中执行插件工具
        let sandbox = NodeJsSandbox::default();
        let mut args = Map::new();
        args.insert("a".into(), json!(19));
        args.insert("b".into(), json!(23));
        let out = sandbox
            .invoke_handler(
                std::path::Path::new(&installed.dir_path),
                "main.js",
                "add",
                &args,
                &json!({}),
            )
            .await
            .expect("node sandbox should execute demo.math");
        assert_eq!(out, "sum=42");

        // 5. 卸载彻底清理
        assert!(store.uninstall("demo.math").unwrap());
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
