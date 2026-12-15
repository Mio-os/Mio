//! Android 宿主机目录浏览与默认工作目录桥接（`AndroidHostFsBridge`）：
//! 经既有单通道 `AndroidBridgeDispatcher`（`host_fs` 域）委托安卓本机 `WorkEnvEngine` / `HostDirectoryBrowser`，
//! 让手机端 Rust 模式原生对齐 `/storage/emulated/0/Mio` 默认工作目录及手机存储/Shizuku/Root 目录根列表。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use mio_model::{HostDirectoryListing, HostDirectoryRoots};
use mio_tools::HostFsBackend;
use serde_json::json;
use std::path::PathBuf;
use std::sync::Arc;

pub struct AndroidHostFsBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidHostFsBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "host_fs", "available", "{}").unwrap_or(false)
    }
}

#[async_trait]
impl HostFsBackend for AndroidHostFsBridge {
    fn default_workspace_dir(&self) -> Option<PathBuf> {
        call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "host_fs",
            "default_workspace_dir",
            "{}",
        )
        .ok()
        .flatten()
        .filter(|s| !s.trim().is_empty())
        .map(PathBuf::from)
    }

    async fn browse_roots(&self, workenv_id: &str) -> Result<HostDirectoryRoots, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "browse_roots",
            json!({ "workenvId": workenv_id }),
        )
        .await
    }

    async fn list_directories(
        &self,
        workenv_id: &str,
        path: &str,
        include_files: bool,
    ) -> Result<HostDirectoryListing, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "list_directories",
            json!({
                "workenvId": workenv_id,
                "path": path,
                "includeFiles": include_files,
            }),
        )
        .await
    }

    async fn create_directory(
        &self,
        workenv_id: &str,
        parent_path: &str,
        name: &str,
    ) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "create_directory",
            json!({
                "workenvId": workenv_id,
                "parentPath": parent_path,
                "name": name,
            }),
        )
        .await
    }

    async fn resolve_default_dir(&self, raw_path: &str) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "resolve_default_dir",
            json!({ "path": raw_path }),
        )
        .await
    }
}
