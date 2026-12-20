//! Android PRoot Linux 容器管理桥接（`AndroidLinuxEnvBridge`）：
//! 经既有单通道 `AndroidBridgeDispatcher`（`linux_env` 域 + `workenv/capability_detail`）委托安卓本机 `WorkEnvEngine.linuxEnv` 与 `probe.get()`。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use mio_model::{LinuxEnvSnapshotDto, WorkEnvCapability};
use mio_tools::LinuxEnvBackend;
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::Arc;

pub struct AndroidLinuxEnvBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidLinuxEnvBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "linux_env", "available", "{}").unwrap_or(false)
    }
}

fn validate_optional_mirror_url(url: &str) -> Result<String, String> {
    if url.chars().any(char::is_control) {
        return Err("镜像下载地址不能包含控制字符".to_string());
    }
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    mio_tools::validate_http_url(trimmed, "url")
}

#[async_trait]
impl LinuxEnvBackend for AndroidLinuxEnvBridge {
    fn workenv_capability(&self) -> Option<WorkEnvCapability> {
        call_bridge_sync::<Option<WorkEnvCapability>>(
            self.dispatcher.as_ref(),
            "workenv",
            "capability_detail",
            "{}",
        )
        .ok()
        .flatten()
    }

    fn container_rootfs_dir(&self, env_id: &str) -> Option<PathBuf> {
        call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "linux_env",
            "rootfs_dir",
            &json!({ "envId": env_id }).to_string(),
        )
        .ok()
        .flatten()
        .filter(|s| !s.trim().is_empty())
        .map(PathBuf::from)
    }

    async fn snapshot(&self, env_ids: &[String]) -> Result<LinuxEnvSnapshotDto, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "snapshot",
            json!({ "envIds": env_ids }),
        )
        .await
    }

    async fn install(&self, env_id: &str, url: &str) -> Result<Option<String>, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "install",
            json!({ "envId": env_id, "url": checked }),
        )
        .await
    }

    async fn start_install(&self, env_id: &str, url: &str) -> Result<bool, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "start_install",
            json!({ "envId": env_id, "url": checked }),
        )
        .await
    }

    async fn reinstall(&self, env_id: &str, url: &str) -> Result<Option<String>, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "reinstall",
            json!({ "envId": env_id, "url": checked }),
        )
        .await
    }

    async fn uninstall(&self, env_id: &str) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "uninstall",
            json!({ "envId": env_id }),
        )
        .await
    }

    async fn image_info(&self, env_id: &str) -> Result<Option<Value>, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "image_info",
            json!({ "envId": env_id }),
        )
        .await
    }

    async fn container_path(&self, env_id: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "container_path",
            json!({ "envId": env_id }),
        )
        .await
    }

    async fn clear_install_failure(&self, env_id: &str) -> Result<(), String> {
        let _: bool = call_bridge(
            &self.dispatcher,
            "linux_env",
            "clear_failure",
            json!({ "envId": env_id }),
        )
        .await?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct CountingDispatcher(AtomicUsize);
    impl AndroidBridgeDispatcher for CountingDispatcher {
        fn call(&self, _domain: &str, op: &str, _payload_json: &str) -> Result<String, String> {
            self.0.fetch_add(1, Ordering::SeqCst);
            let data = if op == "start_install" {
                json!(true)
            } else {
                json!(null)
            };
            Ok(json!({ "ok": true, "data": data }).to_string())
        }
    }

    #[tokio::test]
    async fn linux_env_bridge_allows_empty_default_url_and_rejects_non_http_schemes() {
        let host = Arc::new(CountingDispatcher(AtomicUsize::new(0)));
        let bridge = AndroidLinuxEnvBridge::new(host.clone());
        for bad in [
            "file:///data/local/tmp/rootfs.tar.gz",
            "javascript:alert(1)",
            "https://example.com/\nfoo",
        ] {
            assert!(bridge.install("env-1", bad).await.is_err());
            assert!(bridge.start_install("env-1", bad).await.is_err());
            assert!(bridge.reinstall("env-1", bad).await.is_err());
        }
        assert_eq!(host.0.load(Ordering::SeqCst), 0);

        assert!(bridge.start_install("env-1", "").await.unwrap());
        assert!(bridge
            .install("env-1", "https://mirrors.example.com/alpine.tar.gz")
            .await
            .is_ok());
        assert_eq!(host.0.load(Ordering::SeqCst), 2);
    }
}
