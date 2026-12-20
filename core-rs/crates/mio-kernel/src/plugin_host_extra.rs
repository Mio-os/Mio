//! 插件系统级扩展桥（1:1 对齐 JVM `PluginSystemBridges.kt` 与 `PluginConfigBridges.kt`）：
//! - `mio.stats.storage` (`stats.read`)
//! - `mio.backup.{summary,exportBackup}` (`backup.manage`)
//! - `mio.storage.{scanOrphans,cleanOrphans}` (`storage.clean`)
//! - `mio.debug.{networkLogs,clearNetworkLogs,logcat}` (`debug.read`)
//! - `mio.device.{permissions,mobileStatus,petSettings,updatePetSettings}` (`device.control`)

use crate::AgentKernel;
use mio_model::invalidate_scopes;
use mio_session::BackupEngine;
use serde_json::{json, Value};
use std::fs;
use std::sync::atomic::AtomicBool;

const PET_SETTINGS_NS: &str = "pet_settings";
const PET_SETTINGS_KEY: &str = "default";

pub(crate) fn is_system_extra_bridge(bridge_name: &str) -> bool {
    bridge_name == "__mio_stats_storage"
        || bridge_name.starts_with("__mio_backup_")
        || bridge_name.starts_with("__mio_storage_")
        || bridge_name.starts_with("__mio_debug_")
        || bridge_name.starts_with("__mio_device_")
}

pub(crate) async fn handle_system_extra_bridges(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    match bridge_name {
        "__mio_stats_storage" => {
            let stats = kernel.compute_storage_stats().await?;
            Ok(Some(
                serde_json::to_string(&stats).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_backup_summary" => {
            let data_dir = kernel.data_dir().to_path_buf();
            let db_dir = kernel.databases_dir().to_path_buf();
            let est = tokio::task::spawn_blocking(move || {
                BackupEngine::estimate_with_db_dir(&data_dir, &db_dir)
            })
            .await
            .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&est).map_err(|e| e.to_string())?))
        }
        "__mio_backup_export" => {
            let req: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let raw_name = req
                .get("fileName")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let file_name = sanitize_backup_filename(raw_name);
            let data_dir = kernel.data_dir().to_path_buf();
            let db_dir = kernel.databases_dir().to_path_buf();
            let device = kernel.platform().platform_name.clone();
            let out_dir = data_dir.join("backups");
            let out_path = out_dir.join(&file_name);
            let (zip_bytes, manifest) = tokio::task::spawn_blocking(move || {
                let cancel = AtomicBool::new(false);
                BackupEngine::export_with_db_dir(&data_dir, &db_dir, &device, &cancel)
            })
            .await
            .map_err(|e| e.to_string())??;
            let bytes_len = zip_bytes.len() as i64;
            let write_path = out_path.clone();
            tokio::task::spawn_blocking(move || {
                if let Some(parent) = write_path.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                let fname = write_path
                    .file_name()
                    .and_then(|s| s.to_str())
                    .unwrap_or("backup.zip");
                let tmp = write_path.with_file_name(format!(".{fname}.{}.tmp", uuid::Uuid::new_v4()));
                if let Err(e) = fs::write(&tmp, &zip_bytes) {
                    let _ = fs::remove_file(&tmp);
                    return Err(e.to_string());
                }
                if let Err(e) = fs::rename(&tmp, &write_path) {
                    let _ = fs::remove_file(&tmp);
                    return Err(e.to_string());
                }
                Ok::<(), String>(())
            })
            .await
            .map_err(|e| e.to_string())??;
            Ok(Some(
                json!({
                    "fileName": file_name,
                    "path": out_path.to_string_lossy(),
                    "bytes": bytes_len,
                    "exportedAt": manifest.exported_at,
                    "databaseCount": manifest.databases.len(),
                    "sectionCount": manifest.sections.len(),
                })
                .to_string(),
            ))
        }
        "__mio_storage_scan" => {
            let report = kernel.scan_storage_orphans().await;
            Ok(Some(
                serde_json::to_string(&report).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_storage_clean" => {
            let raw = args.first().map(String::as_str).unwrap_or("[]").trim();
            let categories: Vec<String> = if raw.is_empty() || raw == "null" || raw == "undefined" {
                Vec::new()
            } else {
                serde_json::from_str(raw)
                    .map_err(|_| "mio.storage.cleanOrphans 参数须为分类名数组".to_string())?
            };
            let result = kernel.clean_storage_orphans(categories).await;
            Ok(Some(
                serde_json::to_string(&result).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_debug_netlogs" => {
            let limit = args
                .first()
                .and_then(|s| s.trim().parse::<usize>().ok())
                .filter(|&v| v > 0)
                .unwrap_or(50)
                .clamp(1, 200);
            let logs = kernel.trace().network_logs.list();
            let slice: Vec<_> = logs.into_iter().take(limit).collect();
            Ok(Some(
                serde_json::to_string(&slice).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_debug_clear_netlogs" => {
            kernel.trace().network_logs.clear();
            let _ = kernel
                .events_sender()
                .send(mio_model::ServerEvent::Invalidate {
                    scope: invalidate_scopes::NET_LOG.to_string(),
                    id: None,
                    reply_id: None,
                    message: None,
                    versions: None,
                });
            Ok(Some("true".to_string()))
        }
        "__mio_debug_logcat" => {
            let limit = args
                .first()
                .and_then(|s| s.trim().parse::<usize>().ok())
                .filter(|&v| v > 0)
                .unwrap_or(200)
                .clamp(1, 500);
            let log_path = kernel.data_dir().join("logs").join("mine.log");
            let lines = tokio::task::spawn_blocking(move || read_tail_lines(&log_path, limit))
                .await
                .unwrap_or_default();
            Ok(Some(
                serde_json::to_string(&lines).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_device_permissions" => {
            let plat = kernel.platform();
            let caps = plat.resolved_capabilities();
            let dev_caps = plat.device.as_ref().map(|d| d.capabilities());
            let sandbox_ready = plat
                .sandbox_executor
                .as_ref()
                .map(|s| s.is_ready())
                .unwrap_or(false);
            Ok(Some(
                json!({
                    "platform": plat.platform_name,
                    "capabilities": caps,
                    "accessibility": dev_caps.as_ref().map(|c| c.supports_ui_tree).unwrap_or(false),
                    "screenshot": dev_caps.as_ref().map(|c| c.supports_screenshot).unwrap_or(false),
                    "notifications": dev_caps.as_ref().map(|c| c.supports_notifications).unwrap_or(false),
                    "adbShell": dev_caps.as_ref().map(|c| c.supports_adb_shell).unwrap_or(false),
                    "privilegedFiles": plat.privileged_files.as_ref().map(|f| f.is_active()).unwrap_or(false),
                    "sandboxReady": sandbox_ready,
                })
                .to_string(),
            ))
        }
        "__mio_device_mobile" => {
            let plat = kernel.platform();
            let dev_caps = plat.device.as_ref().map(|d| d.capabilities());
            let available = dev_caps.as_ref().is_some_and(|c| !c.headless);
            Ok(Some(
                json!({
                    "available": available,
                    "platformName": dev_caps.as_ref().map(|c| c.platform_name.as_str()).unwrap_or(plat.platform_name.as_str()),
                    "supportsUiTree": dev_caps.as_ref().map(|c| c.supports_ui_tree).unwrap_or(false),
                    "supportsScreenshot": dev_caps.as_ref().map(|c| c.supports_screenshot).unwrap_or(false),
                    "supportsNotifications": dev_caps.as_ref().map(|c| c.supports_notifications).unwrap_or(false),
                    "supportsAdbShell": dev_caps.as_ref().map(|c| c.supports_adb_shell).unwrap_or(false),
                })
                .to_string(),
            ))
        }
        "__mio_device_pet" => {
            let db = kernel.db().clone();
            let raw = db
                .run_blocking(|d| d.get_server_setting(PET_SETTINGS_NS, PET_SETTINGS_KEY))
                .await
                .map_err(|e| e.to_string())?;
            let val: Value = raw
                .as_deref()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({ "enabled": false, "activePackId": "", "scale": 1.0 }));
            Ok(Some(val.to_string()))
        }
        "__mio_device_update_pet" => {
            let patch: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .ok_or_else(|| "mio.device.updatePetSettings 参数须为 JSON 对象".to_string())?;
            if !patch.is_object() {
                return Err("mio.device.updatePetSettings 参数须为 JSON 对象".to_string());
            }
            let db = kernel.db().clone();
            let existing_raw = db
                .run_blocking(|d| d.get_server_setting(PET_SETTINGS_NS, PET_SETTINGS_KEY))
                .await
                .map_err(|e| e.to_string())?;
            let mut merged: Value = existing_raw
                .as_deref()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({ "enabled": false, "activePackId": "", "scale": 1.0 }));
            if let (Some(dst), Some(src)) = (merged.as_object_mut(), patch.as_object()) {
                for (k, v) in src {
                    dst.insert(k.clone(), v.clone());
                }
            }
            let encoded = merged.to_string();
            let encoded_db = encoded.clone();
            db.run_blocking(move |d| {
                d.upsert_server_setting(PET_SETTINGS_NS, PET_SETTINGS_KEY, &encoded_db)
            })
            .await
            .map_err(|e| e.to_string())?;
            Ok(Some(encoded))
        }
        other => Err(format!("未知系统扩展桥接方法：{other}")),
    }
}

fn sanitize_backup_filename(raw: Option<&str>) -> String {
    let base = raw
        .map(|s| {
            s.chars()
                .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.'))
                .collect::<String>()
        })
        .map(|s| s.trim_start_matches('.').to_string())
        .filter(|s| !s.is_empty() && !s.contains("..") && !s.eq_ignore_ascii_case("zip"))
        .unwrap_or_else(|| format!("mio-backup-{}.zip", crate::runner::now_epoch_ms()));
    if base.ends_with(".zip") {
        base
    } else {
        format!("{base}.zip")
    }
}

fn read_tail_lines(path: &std::path::Path, limit: usize) -> Vec<String> {
    use std::io::{Read, Seek, SeekFrom};
    const MAX_LOG_TAIL_BYTES: u64 = 512 * 1024;
    let Ok(mut file) = fs::File::open(path) else {
        return Vec::new();
    };
    let len = file.metadata().map(|m| m.len()).unwrap_or(0);
    let skipped_prefix = len > MAX_LOG_TAIL_BYTES;
    if skipped_prefix && file.seek(SeekFrom::Start(len - MAX_LOG_TAIL_BYTES)).is_err() {
        return Vec::new();
    }
    let mut buf = Vec::new();
    if file
        .take(MAX_LOG_TAIL_BYTES)
        .read_to_end(&mut buf)
        .is_err()
    {
        return Vec::new();
    }
    let content = String::from_utf8_lossy(&buf);
    let mut iter = content.lines();
    if skipped_prefix {
        // 跳过可能从行中间截断的首段残行
        let _ = iter.next();
    }
    let all: Vec<&str> = iter.collect();
    let skip = all.len().saturating_sub(limit);
    all.into_iter().skip(skip).map(ToOwned::to_owned).collect()
}

pub(crate) async fn resolve_global_sandbox(kernel: &AgentKernel) -> (mio_model::SandboxMode, bool) {
    let cfg_res = kernel.db().run_blocking(|d| d.get_global_config()).await;
    resolve_global_sandbox_from_result(cfg_res)
}

/// 单一真相源解析全局沙箱配置：复用 `EffectiveSessionConfig`（支持历史布尔值），
/// 数据库读取异常时严格 fail-closed 至 `(SandboxMode::Strict, false)`，绝不降级放开为 `Off`。
pub(crate) fn resolve_global_sandbox_from_result(
    cfg_res: Result<Value, mio_db::DbError>,
) -> (mio_model::SandboxMode, bool) {
    match cfg_res {
        Ok(cfg) => {
            let eff = crate::effective_config::EffectiveSessionConfig::merge(cfg, None);
            (eff.resolve_sandbox_mode(), eff.resolve_sandbox_allow_network())
        }
        Err(err) => {
            tracing::warn!(
                error = %err,
                "读取全局沙箱配置失败，按安全闭口策略强制启用严格沙箱并禁网"
            );
            (mio_model::SandboxMode::Strict, false)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::SandboxMode;

    #[test]
    fn resolve_global_sandbox_supports_legacy_bool_and_fails_closed_on_db_error() {
        // 正例 1：历史布尔值 true 必须识别为 Strict
        let (mode, allow_net) = resolve_global_sandbox_from_result(Ok(json!({
            "sandboxMode": true,
            "sandboxNetwork": "deny"
        })));
        assert_eq!(mode, SandboxMode::Strict);
        assert!(!allow_net);

        // 正例 2：规范字符串 "off" + "inherit" 正常解析
        let (mode_off, allow_net_on) = resolve_global_sandbox_from_result(Ok(json!({
            "sandboxMode": "off",
            "sandboxNetwork": "inherit"
        })));
        assert_eq!(mode_off, SandboxMode::Off);
        assert!(allow_net_on);

        // 反例：DB 读取报错必须 fail-closed 到 Strict 且禁网，绝不可降级为 Off
        let (fail_mode, fail_net) = resolve_global_sandbox_from_result(Err(
            mio_db::DbError::Rejected("simulated sqlite error".into()),
        ));
        assert_eq!(fail_mode, SandboxMode::Strict);
        assert!(!fail_net);
    }

    #[test]
    fn sanitize_backup_filename_rejects_dot_only_and_leading_dot_names() {
        assert!(sanitize_backup_filename(Some(".")).starts_with("mio-backup-"));
        assert!(sanitize_backup_filename(Some("..")).starts_with("mio-backup-"));
        assert!(sanitize_backup_filename(Some("...")).starts_with("mio-backup-"));
        assert_eq!(sanitize_backup_filename(Some(".hidden")), "hidden.zip");
        assert_eq!(sanitize_backup_filename(Some("my-snap.zip")), "my-snap.zip");
    }
}
