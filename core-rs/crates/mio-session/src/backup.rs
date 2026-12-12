//! 纯标准无加密 ZIP v3 备份引擎（严格对齐 JVM `DataBackup.kt` 与提交 `bf24db05d`）：
//! 已彻底移除旧 `.mcb` 加密容器与密码参数，统一为透明标准 ZIP（`manifest.json` 置首 + Zip-Slip 防护 + 分段校验）。

use mio_model::{
    BackupDatabaseInfo, BackupSection, BackupSectionEstimate, DataBackupEstimate,
    DataBackupInspection, DataBackupManifest, DataBackupResult, DATA_BACKUP_FORMAT_VERSION,
};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::fs;
use std::io::{Cursor, Read, Write};
use std::path::{Component, Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MANIFEST_NAME: &str = "manifest.json";
const BACKUP_DIRS: &[&str] = &["databases", "skills", "plugins", "media", "workenvs", "attachments"];
const BACKUP_TOP_FILES: &[&str] = &[
    "automations.json",
    "user_profile.json",
    "tool_settings.json",
    "tool_descriptions.json",
    "web_search.json",
];

pub struct BackupEngine;

impl BackupEngine {
    /// 导出前体积预估（对齐 `GET /api/v1/backup/estimate`）。
    pub fn estimate(data_dir: &Path) -> DataBackupEstimate {
        let mut sections = Vec::new();
        let mut total_bytes = 0i64;
        for dir_name in BACKUP_DIRS {
            let full = data_dir.join(dir_name);
            let mut files = Vec::new();
            if full.is_dir() {
                collect_files(data_dir, &full, &mut files);
            }
            let filtered: Vec<_> = files
                .into_iter()
                .filter(|(rel, _)| !rel.ends_with("-wal") && !rel.ends_with("-shm"))
                .collect();
            let mut bytes = 0i64;
            for (_, p) in &filtered {
                if let Ok(m) = fs::metadata(p) {
                    bytes += m.len() as i64;
                }
            }
            if !filtered.is_empty() {
                total_bytes += bytes;
                sections.push(BackupSectionEstimate {
                    name: (*dir_name).to_string(),
                    bytes,
                    file_count: filtered.len() as i32,
                });
            }
        }
        let mut cfg_bytes = 0i64;
        let mut cfg_count = 0i32;
        for fname in BACKUP_TOP_FILES {
            let p = data_dir.join(fname);
            if let Ok(m) = fs::metadata(&p) {
                if m.is_file() {
                    cfg_bytes += m.len() as i64;
                    cfg_count += 1;
                }
            }
        }
        if cfg_count > 0 {
            total_bytes += cfg_bytes;
            sections.push(BackupSectionEstimate {
                name: "config".to_string(),
                bytes: cfg_bytes,
                file_count: cfg_count,
            });
        }
        DataBackupEstimate {
            total_bytes,
            sections,
        }
    }

    /// 只读预览标准 ZIP 备份包 `manifest.json`（对齐 `POST /api/v1/backup/inspect`）。
    pub fn inspect(zip_bytes: &[u8]) -> Result<DataBackupInspection, String> {
        let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
            .map_err(|e| format!("不是有效的标准 ZIP 备份包：{e}"))?;
        if archive.is_empty() {
            return Err("备份包为空。".to_string());
        }
        let manifest: DataBackupManifest = {
            let mut first = archive.by_index(0).map_err(|e| e.to_string())?;
            if first.name() != MANIFEST_NAME {
                return Err("备份格式错误：manifest.json 必须是第一个 ZIP 条目。".to_string());
            }
            let mut raw = Vec::new();
            first.read_to_end(&mut raw).map_err(|e| e.to_string())?;
            serde_json::from_slice(&raw)
                .map_err(|e| format!("manifest.json 解析失败：{e}"))?
        };
        if manifest.format_version != DATA_BACKUP_FORMAT_VERSION {
            return Err(format!(
                "不支持的备份格式版本：v{}（当前仅支持纯标准 ZIP v{}）",
                manifest.format_version, DATA_BACKUP_FORMAT_VERSION
            ));
        }
        let version = manifest.format_version;
        Ok(DataBackupInspection {
            manifest,
            format_version: version,
        })
    }

    /// 导出纯标准无加密 ZIP v3（对齐 `POST /api/v1/backup/export`）。
    pub fn export(
        data_dir: &Path,
        device: &str,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        let mut section_groups: BTreeMap<String, Vec<(String, PathBuf)>> = BTreeMap::new();
        for dir_name in BACKUP_DIRS {
            let full = data_dir.join(dir_name);
            if full.is_dir() {
                let mut collected = Vec::new();
                collect_files(data_dir, &full, &mut collected);
                collected.sort_by(|a, b| a.0.cmp(&b.0));
                if !collected.is_empty() {
                    section_groups.insert((*dir_name).to_string(), collected);
                }
            }
        }
        let mut top_cfg = Vec::new();
        for fname in BACKUP_TOP_FILES {
            let p = data_dir.join(fname);
            if p.is_file() {
                top_cfg.push(((*fname).to_string(), p));
            }
        }
        let ws_meta = data_dir.join("workenv").join("workspaces").join("workspaces.json");
        if ws_meta.is_file() {
            top_cfg.push(("workenv/workspaces/workspaces.json".to_string(), ws_meta));
        }
        if !top_cfg.is_empty() {
            top_cfg.sort_by(|a, b| a.0.cmp(&b.0));
            section_groups.insert("config".to_string(), top_cfg);
        }

        let mut databases = Vec::new();
        let mut sections = Vec::new();
        let mut payloads: Vec<(String, Vec<u8>)> = Vec::new();

        for (sec_name, files) in section_groups {
            let mut sec_hasher = Sha256::new();
            let mut sec_bytes = 0i64;
            let mut sec_count = 0i32;

            for (rel, path) in files {
                if rel.ends_with("-wal") || rel.ends_with("-shm") {
                    continue;
                }
                let bytes = fs::read(&path).map_err(|e| format!("读取备份文件 {rel} 失败：{e}"))?;
                let file_sha = sha256_hex(&bytes);
                sec_hasher.update(rel.as_bytes());
                sec_hasher.update(file_sha.as_bytes());
                sec_bytes += bytes.len() as i64;
                sec_count += 1;

                if sec_name == "databases" && rel.ends_with(".db") {
                    let db_name = Path::new(&rel)
                        .file_name()
                        .and_then(|s| s.to_str())
                        .unwrap_or(&rel)
                        .to_string();
                    databases.push(BackupDatabaseInfo {
                        name: db_name,
                        schema_version: 1,
                        identity_hash: String::new(),
                        bytes: bytes.len() as i64,
                        sha256: file_sha,
                    });
                }
                payloads.push((rel, bytes));
            }

            if sec_count > 0 {
                sections.push(BackupSection {
                    name: sec_name,
                    file_count: sec_count,
                    bytes: sec_bytes,
                    sha256: hex_lower(&sec_hasher.finalize()),
                });
            }
        }

        let manifest = DataBackupManifest {
            format_version: DATA_BACKUP_FORMAT_VERSION,
            app_version_name: env!("CARGO_PKG_VERSION").to_string(),
            app_version_code: 1,
            exported_at: now_epoch_ms(),
            device: device.to_string(),
            files_dir: data_dir.to_string_lossy().to_string(),
            databases,
            sections,
            refs: BTreeMap::new(),
        };

        let mut zip_buf = Cursor::new(Vec::new());
        {
            let mut zip = ZipWriter::new(&mut zip_buf);
            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

            zip.start_file(MANIFEST_NAME, opts)
                .map_err(|e| e.to_string())?;
            let manifest_json =
                serde_json::to_vec_pretty(&manifest).map_err(|e| e.to_string())?;
            zip.write_all(&manifest_json).map_err(|e| e.to_string())?;

            for (rel, bytes) in payloads {
                zip.start_file(&rel, opts).map_err(|e| e.to_string())?;
                zip.write_all(&bytes).map_err(|e| e.to_string())?;
            }
            zip.finish().map_err(|e| e.to_string())?;
        }
        Ok((zip_buf.into_inner(), manifest))
    }

    /// 导入纯标准 ZIP v3 备份至 `target_dir`（严格 Zip-Slip 拦截与数据库 SHA-256 核验，对齐 `POST /api/v1/backup/import`）。
    pub fn import(zip_bytes: &[u8], target_dir: &Path) -> Result<DataBackupResult, String> {
        let inspection = Self::inspect(zip_bytes)?;
        let expected_db_hashes: BTreeMap<String, String> = inspection
            .manifest
            .databases
            .iter()
            .map(|d| (d.name.clone(), d.sha256.clone()))
            .collect();

        let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
            .map_err(|e| format!("打开 ZIP 备份包失败：{e}"))?;
        let mut restored = 0usize;
        for idx in 1..archive.len() {
            let mut entry = archive.by_index(idx).map_err(|e| e.to_string())?;
            let name = entry.name().to_string();
            if entry.is_dir() {
                continue;
            }
            let dest = safe_join(target_dir, &name)?;
            let mut buf = Vec::new();
            entry.read_to_end(&mut buf).map_err(|e| e.to_string())?;

            if let Some(fname) = Path::new(&name).file_name().and_then(|s| s.to_str()) {
                if let Some(want) = expected_db_hashes.get(fname) {
                    if !want.is_empty() && sha256_hex(&buf) != *want {
                        return Err(format!("数据库文件校验失败（SHA-256 不匹配）：{name}"));
                    }
                }
            }
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            fs::write(&dest, &buf).map_err(|e| e.to_string())?;
            restored += 1;
        }

        Ok(DataBackupResult::NeedsRestart {
            message: Some(format!(
                "远端节点已完成覆盖恢复（共还原 {restored} 个文件），请重启远端服务端进程使新数据生效"
            )),
        })
    }
}

fn collect_files(base: &Path, dir: &Path, out: &mut Vec<(String, PathBuf)>) {
    let Ok(rd) = fs::read_dir(dir) else {
        return;
    };
    for entry in rd.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_files(base, &path, out);
        } else if path.is_file() {
            if let Ok(rel) = path.strip_prefix(base) {
                let norm = rel.to_string_lossy().replace('\\', "/");
                out.push((norm, path));
            }
        }
    }
}

fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let p = Path::new(rel);
    if p.is_absolute() {
        return Err(format!("非法备份路径（绝对路径）：{rel}"));
    }
    let mut out = root.to_path_buf();
    for comp in p.components() {
        match comp {
            Component::Normal(seg) => out.push(seg),
            Component::CurDir => {}
            _ => return Err(format!("非法备份路径（目录穿越）：{rel}")),
        }
    }
    Ok(out)
}

fn sha256_hex(bytes: &[u8]) -> String {
    hex_lower(&Sha256::digest(bytes))
}

fn hex_lower(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
