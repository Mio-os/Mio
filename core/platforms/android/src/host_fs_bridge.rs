//! Android 宿主机目录浏览与默认工作目录桥接（`AndroidHostFsBridge`）：
//! 经既有单通道 `AndroidBridgeDispatcher`（`host_fs` 域）委托安卓本机 `HostDirectoryBrowser`，
//! 让手机端 Rust 模式原生对齐 `/storage/emulated/0/Mio` 默认工作目录及手机存储/Shizuku/Root 目录根列表。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use base64::Engine;
use mio_model::{HostDirectoryListing, HostDirectoryRoots};
use mio_tools::{HostFsBackend, PrivilegedDirEntry, PrivilegedFileBackend};
use serde::Deserialize;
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

    async fn browse_roots(&self, workspace_id: &str) -> Result<HostDirectoryRoots, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "browse_roots",
            json!({ "workspaceId": workspace_id }),
        )
        .await
    }

    async fn list_directories(
        &self,
        workspace_id: &str,
        path: &str,
        include_files: bool,
    ) -> Result<HostDirectoryListing, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "list_directories",
            json!({
                "workspaceId": workspace_id,
                "path": path,
                "includeFiles": include_files,
            }),
        )
        .await
    }

    async fn create_directory(
        &self,
        workspace_id: &str,
        parent_path: &str,
        name: &str,
    ) -> Result<Option<String>, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "create_directory",
            json!({
                "workspaceId": workspace_id,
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

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PrivReadResponse {
    bytes_base64: String,
    #[serde(default)]
    total_bytes: u64,
}

#[async_trait]
impl PrivilegedFileBackend for AndroidHostFsBridge {
    fn is_active(&self) -> bool {
        call_bridge_sync::<bool>(self.dispatcher.as_ref(), "host_fs", "priv_active", "{}")
            .unwrap_or(false)
    }

    fn allowed_host_roots(&self) -> Vec<PathBuf> {
        call_bridge_sync::<Vec<String>>(
            self.dispatcher.as_ref(),
            "host_fs",
            "allowed_host_roots",
            "{}",
        )
        .unwrap_or_default()
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .collect()
    }

    async fn list_dir(
        &self,
        path: &str,
        max_entries: usize,
    ) -> Result<Vec<PrivilegedDirEntry>, String> {
        call_bridge(
            &self.dispatcher,
            "host_fs",
            "priv_list_dir",
            json!({ "path": path, "maxEntries": max_entries }),
        )
        .await
    }

    async fn read_bytes(&self, path: &str, max_bytes: usize) -> Result<(Vec<u8>, u64), String> {
        let resp: PrivReadResponse = call_bridge(
            &self.dispatcher,
            "host_fs",
            "priv_read_bytes",
            json!({ "path": path, "maxBytes": max_bytes }),
        )
        .await?;
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(resp.bytes_base64.trim())
            .map_err(|e| format!("特权文件 Base64 解码失败：{e}"))?;
        let total = resp.total_bytes.max(bytes.len() as u64);
        Ok((bytes, total))
    }

    async fn write_bytes(&self, path: &str, bytes: &[u8]) -> Result<(), String> {
        let b64 = base64::engine::general_purpose::STANDARD.encode(bytes);
        let _: serde_json::Value = call_bridge(
            &self.dispatcher,
            "host_fs",
            "priv_write_bytes",
            json!({ "path": path, "bytesBase64": b64 }),
        )
        .await?;
        Ok(())
    }

    async fn delete_path(&self, path: &str) -> Result<(), String> {
        let _: serde_json::Value = call_bridge(
            &self.dispatcher,
            "host_fs",
            "priv_delete",
            json!({ "path": path }),
        )
        .await?;
        Ok(())
    }

    async fn move_path(&self, src: &str, dst: &str) -> Result<(), String> {
        let _: serde_json::Value = call_bridge(
            &self.dispatcher,
            "host_fs",
            "priv_move",
            json!({ "source": src, "dest": dst }),
        )
        .await?;
        Ok(())
    }
}
