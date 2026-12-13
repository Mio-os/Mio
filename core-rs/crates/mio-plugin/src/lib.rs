//! 插件清单校验、三档安装围栏（常规/隐私/高敏二次确认）与跨进程 Node `--permission` JS 沙箱。

pub mod manifest;
pub mod sandbox;
pub mod store;
pub mod ws_bridge;

pub use manifest::{classify_risk, validate_manifest};
pub use sandbox::{NodeJsSandbox, PluginToolAdapter};
pub use store::PluginStore;
pub use ws_bridge::ws_exchange;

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
}
