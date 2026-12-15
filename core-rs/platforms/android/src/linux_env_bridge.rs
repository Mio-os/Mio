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
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "install",
            json!({ "envId": env_id, "url": url }),
        )
        .await
    }

    async fn start_install(&self, env_id: &str, url: &str) -> Result<bool, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "start_install",
            json!({ "envId": env_id, "url": url }),
        )
        .await
    }

    async fn reinstall(&self, env_id: &str, url: &str) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "linux_env",
            "reinstall",
            json!({ "envId": env_id, "url": url }),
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
