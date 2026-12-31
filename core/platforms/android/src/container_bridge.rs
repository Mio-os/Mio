//! Android PRoot Linux 容器管理桥接（`AndroidContainerBridge`）：
//! 经既有单通道 `AndroidBridgeDispatcher`（统一 `"container"` 域）委托安卓本机容器引擎与能力探针。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use mio_model::{ContainerCapability, ContainerRuntimeSnapshotDto};
use mio_tools::LinuxContainerBackend;
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::Arc;

pub struct AndroidContainerBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidContainerBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "container", "available", "{}").unwrap_or(false)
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
impl LinuxContainerBackend for AndroidContainerBridge {
    fn container_capability(&self) -> Option<ContainerCapability> {
        call_bridge_sync::<Option<ContainerCapability>>(
            self.dispatcher.as_ref(),
            "container",
            "capability_detail",
            "{}",
        )
        .ok()
        .flatten()
    }

    fn container_rootfs_dir(&self, container_id: &str) -> Option<PathBuf> {
        call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "container",
            "rootfs_dir",
            &json!({ "containerId": container_id }).to_string(),
        )
        .ok()
        .flatten()
        .filter(|s| !s.trim().is_empty())
        .map(PathBuf::from)
    }

    async fn snapshot(
        &self,
        container_ids: &[String],
    ) -> Result<ContainerRuntimeSnapshotDto, String> {
        call_bridge(
            &self.dispatcher,
            "container",
            "snapshot",
            json!({ "containerIds": container_ids }),
        )
        .await
    }

    async fn install(&self, container_id: &str, url: &str) -> Result<Option<String>, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "container",
            "install",
            json!({ "containerId": container_id, "url": checked }),
        )
        .await
    }

    async fn start_install(&self, container_id: &str, url: &str) -> Result<bool, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "container",
            "start_install",
            json!({ "containerId": container_id, "url": checked }),
        )
        .await
    }

    async fn reinstall(&self, container_id: &str, url: &str) -> Result<Option<String>, String> {
        let checked = validate_optional_mirror_url(url)?;
        call_bridge(
            &self.dispatcher,
            "container",
            "reinstall",
            json!({ "containerId": container_id, "url": checked }),
        )
        .await
    }

    async fn uninstall(&self, container_id: &str) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "container",
            "uninstall",
            json!({ "containerId": container_id }),
        )
        .await
    }

    async fn image_info(&self, container_id: &str) -> Result<Option<Value>, String> {
        call_bridge(
            &self.dispatcher,
            "container",
            "image_info",
            json!({ "containerId": container_id }),
        )
        .await
    }

    async fn container_path(&self, container_id: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "container",
            "container_path",
            json!({ "containerId": container_id }),
        )
        .await
    }

    async fn clear_install_failure(&self, container_id: &str) -> Result<(), String> {
        let _: bool = call_bridge(
            &self.dispatcher,
            "container",
            "clear_failure",
            json!({ "containerId": container_id }),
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
    async fn container_bridge_allows_empty_default_url_and_rejects_non_http_schemes() {
        let host = Arc::new(CountingDispatcher(AtomicUsize::new(0)));
        let bridge = AndroidContainerBridge::new(host.clone());
        for bad in [
            "file:///data/local/tmp/rootfs.tar.gz",
            "javascript:alert(1)",
            "https://example.com/\nfoo",
        ] {
            assert!(bridge.install("ctr-1", bad).await.is_err());
            assert!(bridge.start_install("ctr-1", bad).await.is_err());
            assert!(bridge.reinstall("ctr-1", bad).await.is_err());
        }
        assert_eq!(host.0.load(Ordering::SeqCst), 0);

        assert!(bridge.start_install("ctr-1", "").await.unwrap());
        assert!(bridge
            .install("ctr-1", "https://mirrors.example.com/alpine.tar.gz")
            .await
            .is_ok());
        assert_eq!(host.0.load(Ordering::SeqCst), 2);
    }
}
