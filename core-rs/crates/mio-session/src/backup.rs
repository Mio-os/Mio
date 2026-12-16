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
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MANIFEST_NAME: &str = "manifest.json";
const MAX_BACKUP_ENTRIES: usize = 50_000;
const MAX_SINGLE_ENTRY_BYTES: u64 = 256 * 1024 * 1024;
const MAX_TOTAL_UNCOMPRESSED_BYTES: u64 = 1024 * 1024 * 1024;
const SNAP_TMP_PREFIX: &str = ".mio-backup-snap-";
const BACKUP_DIRS: &[&str] = &[
    "databases",
    "part_blobs",
    "skills",
    "plugins",
    "media",
    "avatars",
    "assistant_assets",
    "creation",
    "comfy-workflows",
    "comfy-image-jobs",
    "videos",
    "session-log",
    "session_logs",
    "context-views",
    "subagents",
    "todo",
    "workenv",
    "workenvs",
    "attachments",
];
const BACKUP_TOP_FILES: &[&str] = &[
    "user_profile.json",
    "tool_settings.json",
    "tool_descriptions.json",
    "web_search.json",
    "creation_tasks.json",
];

pub struct BackupEngine;

impl BackupEngine {
    /// 导出前体积预估（对齐 `GET /api/v1/backup/estimate`）。
    pub fn estimate(data_dir: &Path) -> DataBackupEstimate {
        Self::estimate_with_db_dir(data_dir, &data_dir.join("databases"))
    }

    /// 导出前体积预估（支持 Android `files/` 与同级 `databases/` 分离目录布局）。
    pub fn estimate_with_db_dir(data_dir: &Path, databases_dir: &Path) -> DataBackupEstimate {
        let mut sections = Vec::new();
        let mut total_bytes = 0i64;
        for dir_name in BACKUP_DIRS {
            let mut files = Vec::new();
            if *dir_name == "databases" {
                if databases_dir.is_dir() {
                    let _ = collect_files_prefixed(databases_dir, databases_dir, "databases", &mut files);
                }
            } else {
                let full = data_dir.join(dir_name);
                if full.is_dir() {
                    let _ = collect_files(data_dir, &full, &mut files);
                }
            }
            let filtered: Vec<_> = files
                .into_iter()
                .filter(|(rel, _)| !is_transient_db_file(rel))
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
        Self::export_cancellable(data_dir, device, &AtomicBool::new(false))
    }

    /// 可取消版 ZIP v3 导出（配合 `POST /api/v1/backup/cancel` 实时中止）。
    pub fn export_cancellable(
        data_dir: &Path,
        device: &str,
        cancel: &AtomicBool,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        Self::export_with_db_dir(data_dir, &data_dir.join("databases"), device, cancel)
    }

    /// 支持分离 `databases_dir`（Android `/data/user/0/<pkg>/databases`）的 ZIP v3 导出。
    pub fn export_with_db_dir(
        data_dir: &Path,
        databases_dir: &Path,
        device: &str,
        cancel: &AtomicBool,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        let mut section_groups: BTreeMap<String, Vec<(String, PathBuf)>> = BTreeMap::new();
        for dir_name in BACKUP_DIRS {
            if cancel.load(Ordering::Relaxed) {
                return Err("备份导出已取消。".to_string());
            }
            let mut collected = Vec::new();
            if *dir_name == "databases" {
                if databases_dir.is_dir() {
                    collect_files_prefixed(databases_dir, databases_dir, "databases", &mut collected)?;
                }
            } else {
                let full = data_dir.join(dir_name);
                if full.is_dir() {
                    collect_files(data_dir, &full, &mut collected)?;
                }
            }
            collected.sort_by(|a, b| a.0.cmp(&b.0));
            if !collected.is_empty() {
                section_groups.insert((*dir_name).to_string(), collected);
            }
        }
        let mut top_cfg = Vec::new();
        for fname in BACKUP_TOP_FILES {
            let p = data_dir.join(fname);
            if p.is_file() {
                top_cfg.push(((*fname).to_string(), p));
            }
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
                if cancel.load(Ordering::Relaxed) {
                    return Err("备份导出已取消。".to_string());
                }
                if is_transient_db_file(&rel) {
                    continue;
                }
                let (bytes, db_meta) = if sec_name == "databases" && rel.ends_with(".db") {
                    let snap = snapshot_sqlite_database(&path)?;
                    (snap.bytes, Some((snap.schema_version, snap.identity_hash)))
                } else {
                    let raw =
                        fs::read(&path).map_err(|e| format!("读取备份文件 {rel} 失败：{e}"))?;
                    (raw, None)
                };
                let file_sha = sha256_hex(&bytes);
                sec_hasher.update(rel.as_bytes());
                sec_hasher.update(file_sha.as_bytes());
                sec_bytes += bytes.len() as i64;
                sec_count += 1;

                if let Some((schema_version, identity_hash)) = db_meta {
                    let db_name = Path::new(&rel)
                        .file_name()
                        .and_then(|s| s.to_str())
                        .unwrap_or(&rel)
                        .to_string();
                    databases.push(BackupDatabaseInfo {
                        name: db_name,
                        schema_version,
                        identity_hash,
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

    /// 导入纯标准 ZIP v3 备份至 `target_dir`（严格 Zip-Slip 拦截、全段 SHA-256 核验、暂存原子切换与清旧 WAL/SHM）。
    pub fn import(zip_bytes: &[u8], target_dir: &Path) -> Result<DataBackupResult, String> {
        Self::import_cancellable(zip_bytes, target_dir, &AtomicBool::new(false))
    }

    /// 可取消版 ZIP v3 导入：先在临时暂存目录解包并完成 DB 与全部分段 SHA-256 校验，通过后再落入目标目录并清理旧 `-wal`/`-shm`。
    pub fn import_cancellable(
        zip_bytes: &[u8],
        target_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        Self::import_with_db_dir(zip_bytes, target_dir, &target_dir.join("databases"), cancel)
    }

    /// 在线安全导入：全量校验 ZIP、数据库 `PRAGMA quick_check` 与分段 SHA-256，
    /// 写入 `<target_dir>/.pending_restore/` 待重启应用，绝不覆写运行中已打开的 SQLite WAL 文件。
    pub fn stage_pending_import_with_db_dir(
        zip_bytes: &[u8],
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        let pending_root = target_dir.join(".pending_restore");
        let payload_dir = pending_root.join("payload");
        let _ = fs::remove_dir_all(&pending_root);
        fs::create_dir_all(&payload_dir).map_err(|e| format!("创建待恢复暂存目录失败：{e}"))?;
        let staged = match unpack_and_verify_to_dir(
            zip_bytes,
            target_dir,
            databases_dir,
            &payload_dir,
            cancel,
        ) {
            Ok(list) => list,
            Err(e) => {
                let _ = fs::remove_dir_all(&pending_root);
                return Err(e);
            }
        };
        let ready_json = serde_json::to_vec(&staged).map_err(|e| e.to_string())?;
        fs::write(pending_root.join("ready.json"), ready_json)
            .map_err(|e| format!("写入待恢复标记失败：{e}"))?;
        Ok(DataBackupResult::NeedsRestart {
            message: Some(format!(
                "已完成全量校验并暂存 {} 个备份文件（未触碰在线数据库），重启后将自动原子恢复",
                staged.len()
            )),
        })
    }

    /// 开库前调用（零 SQLite 句柄打开时）：将 `.pending_restore/` 原子落盘并清理旧 WAL/SHM。
    pub fn apply_pending_restore_before_open(
        target_dir: &Path,
        databases_dir: &Path,
    ) -> Result<usize, String> {
        let pending_root = target_dir.join(".pending_restore");
        let ready_file = pending_root.join("ready.json");
        if !ready_file.is_file() {
            return Ok(0);
        }
        let payload_dir = pending_root.join("payload");
        let raw = fs::read(&ready_file).map_err(|e| format!("读取待恢复清单失败：{e}"))?;
        let rel_paths: Vec<String> =
            serde_json::from_slice(&raw).map_err(|e| format!("解析待恢复清单失败：{e}"))?;
        for rel in &rel_paths {
            let src = safe_join(&payload_dir, rel)?;
            let dst = resolve_restore_destination(target_dir, databases_dir, rel)?;
            if let Some(parent) = dst.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            if rel.ends_with(".db") {
                let _ = fs::remove_file(PathBuf::from(format!("{}-wal", dst.display())));
                let _ = fs::remove_file(PathBuf::from(format!("{}-shm", dst.display())));
            }
            fs::copy(&src, &dst).map_err(|e| format!("应用待恢复文件 {rel} 失败：{e}"))?;
        }
        let _ = fs::remove_dir_all(&pending_root);
        Ok(rel_paths.len())
    }

    /// 支持分离 `databases_dir` 与 JVM ZIP 布局（`db/*.db`、`files/<section>/...`）的双向互通导入（离线直写）。
    pub fn import_with_db_dir(
        zip_bytes: &[u8],
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        static STAGE_SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
        let stage_dir = target_dir.join(format!(
            ".backup_import_stage_{}_{}_{}",
            std::process::id(),
            now_epoch_ms(),
            STAGE_SEQ.fetch_add(1, Ordering::Relaxed)
        ));
        fs::create_dir_all(&stage_dir).map_err(|e| format!("创建导入暂存目录失败：{e}"))?;

        let outcome = (|| -> Result<usize, String> {
            let staged_rel_paths = unpack_and_verify_to_dir(
                zip_bytes,
                target_dir,
                databases_dir,
                &stage_dir,
                cancel,
            )?;
            for rel in &staged_rel_paths {
                let src = safe_join(&stage_dir, rel)?;
                let dst = resolve_restore_destination(target_dir, databases_dir, rel)?;
                if let Some(parent) = dst.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                if rel.ends_with(".db") {
                    let _ = fs::remove_file(PathBuf::from(format!("{}-wal", dst.display())));
                    let _ = fs::remove_file(PathBuf::from(format!("{}-shm", dst.display())));
                }
                fs::copy(&src, &dst).map_err(|e| format!("还原文件 {rel} 失败：{e}"))?;
            }
            Ok(staged_rel_paths.len())
        })();

        let _ = fs::remove_dir_all(&stage_dir);
        let restored = outcome?;
        Ok(DataBackupResult::NeedsRestart {
            message: Some(format!(
                "已完成校验并恢复（共还原 {restored} 个文件，已清理旧 WAL），请重启服务使新数据生效"
            )),
        })
    }
}

fn unpack_and_verify_to_dir(
    zip_bytes: &[u8],
    target_dir: &Path,
    databases_dir: &Path,
    stage_dir: &Path,
    cancel: &AtomicBool,
) -> Result<Vec<String>, String> {
    unpack_and_verify_with_limits(
        zip_bytes,
        target_dir,
        databases_dir,
        stage_dir,
        cancel,
        MAX_SINGLE_ENTRY_BYTES,
        MAX_TOTAL_UNCOMPRESSED_BYTES,
    )
}

fn unpack_and_verify_with_limits(
    zip_bytes: &[u8],
    target_dir: &Path,
    databases_dir: &Path,
    stage_dir: &Path,
    cancel: &AtomicBool,
    max_entry_bytes: u64,
    max_total_bytes: u64,
) -> Result<Vec<String>, String> {
    let inspection = BackupEngine::inspect(zip_bytes)?;
    let expected_db_hashes: BTreeMap<String, String> = inspection
        .manifest
        .databases
        .iter()
        .map(|d| (d.name.clone(), d.sha256.clone()))
        .collect();
    let expected_section_hashes: BTreeMap<String, String> = inspection
        .manifest
        .sections
        .iter()
        .filter(|s| !s.sha256.is_empty())
        .map(|s| (s.name.clone(), s.sha256.clone()))
        .collect();

    let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
        .map_err(|e| format!("打开 ZIP 备份包失败：{e}"))?;
    if archive.len() > MAX_BACKUP_ENTRIES {
        return Err(format!(
            "备份包条目数过多（{} > {}），疑似 ZIP 炸弹，已拒绝导入。",
            archive.len(),
            MAX_BACKUP_ENTRIES
        ));
    }
    let mut staged_rel_paths: Vec<String> = Vec::new();
    let mut section_entries: BTreeMap<String, Vec<(String, String, PathBuf)>> = BTreeMap::new();
    let mut total_uncompressed: u64 = 0;

    for idx in 1..archive.len() {
        if cancel.load(Ordering::Relaxed) {
            return Err("备份导入已取消。".to_string());
        }
        let entry = archive.by_index(idx).map_err(|e| e.to_string())?;
        let raw_name = entry.name().replace('\\', "/");
        if entry.is_dir() {
            continue;
        }
        if entry.is_symlink()
            || entry
                .unix_mode()
                .is_some_and(|m| (m & 0o170000) == 0o120000)
        {
            return Err(format!("非法备份条目（禁止符号链接）：{raw_name}"));
        }
        let stage_dest = safe_join(stage_dir, &raw_name)?;
        let _ = resolve_restore_destination(target_dir, databases_dir, &raw_name)?;

        let remaining_total = max_total_bytes.saturating_sub(total_uncompressed);
        let read_cap = max_entry_bytes.min(remaining_total);
        let mut buf = Vec::new();
        entry
            .take(read_cap.saturating_add(1))
            .read_to_end(&mut buf)
            .map_err(|e| e.to_string())?;
        if buf.len() as u64 > read_cap {
            return Err(format!(
                "备份解压体积超过安全上限（条目 {raw_name} 超出单文件 {max_entry_bytes} / 总量 {max_total_bytes} 字节），疑似 ZIP 炸弹，已拒绝导入。"
            ));
        }
        total_uncompressed = total_uncompressed.saturating_add(buf.len() as u64);
        let file_sha = sha256_hex(&buf);

        if let Some(fname) = raw_name
            .strip_prefix("databases/")
            .or_else(|| raw_name.strip_prefix("db/"))
        {
            if !fname.contains('/') {
                if let Some(want) = expected_db_hashes.get(fname) {
                    if !want.is_empty() && file_sha != *want {
                        return Err(format!("数据库文件校验失败（SHA-256 不匹配）：{raw_name}"));
                    }
                }
            }
        }

        if let Some(parent) = stage_dest.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        fs::write(&stage_dest, &buf).map_err(|e| e.to_string())?;

        if (raw_name.starts_with("databases/") || raw_name.starts_with("db/"))
            && raw_name.ends_with(".db")
        {
            verify_sqlite_file(&stage_dest, &raw_name)?;
        }

        let sec_name = classify_backup_section(&raw_name);
        section_entries
            .entry(sec_name)
            .or_default()
            .push((raw_name.clone(), file_sha, stage_dest));
        staged_rel_paths.push(raw_name);
    }

    for (sec_name, want_sha) in &expected_section_hashes {
        let Some(mut entries) = section_entries.remove(sec_name) else {
            return Err(format!("备份分段缺失：{sec_name}"));
        };
        entries.sort_by(|a, b| a.0.cmp(&b.0));
        let mut rust_hasher = Sha256::new();
        for (rel, fsha, _) in &entries {
            rust_hasher.update(rel.as_bytes());
            rust_hasher.update(fsha.as_bytes());
        }
        let got_rust = hex_lower(&rust_hasher.finalize());
        if got_rust != *want_sha {
            let mut jvm_hasher = Sha256::new();
            for (rel, _, staged_path) in &entries {
                let raw = fs::read(staged_path).map_err(|e| e.to_string())?;
                jvm_hasher.update(rel.as_bytes());
                jvm_hasher.update([0u8]);
                jvm_hasher.update((raw.len() as u64).to_be_bytes());
                jvm_hasher.update(&raw);
            }
            let got_jvm = hex_lower(&jvm_hasher.finalize());
            if got_jvm != *want_sha {
                return Err(format!("备份分段完整性校验失败（SHA-256 不匹配）：{sec_name}"));
            }
        }
    }

    Ok(staged_rel_paths)
}

fn classify_backup_section(rel: &str) -> String {
    if rel.starts_with("db/") {
        return "db".to_string();
    }
    if rel.starts_with("datastore/") {
        return "datastore".to_string();
    }
    if rel.starts_with("shared_prefs/") {
        return "shared_prefs".to_string();
    }
    if let Some(rest) = rel.strip_prefix("files/") {
        if let Some((sub, _)) = rest.split_once('/') {
            return format!("files/{sub}");
        }
    }
    if let Some((first, _)) = rel.split_once('/') {
        if BACKUP_DIRS.contains(&first) {
            return first.to_string();
        }
    }
    "config".to_string()
}

fn resolve_restore_destination(
    target_dir: &Path,
    databases_dir: &Path,
    rel: &str,
) -> Result<PathBuf, String> {
    if let Some(rest) = rel.strip_prefix("databases/").or_else(|| rel.strip_prefix("db/")) {
        return safe_join(databases_dir, rest);
    }
    if let Some(rest) = rel.strip_prefix("files/") {
        return safe_join(target_dir, rest);
    }
    safe_join(target_dir, rel)
}

fn collect_files_prefixed(
    base: &Path,
    dir: &Path,
    prefix: &str,
    out: &mut Vec<(String, PathBuf)>,
) -> Result<(), String> {
    let rd = fs::read_dir(dir)
        .map_err(|e| format!("读取备份目录 {} 失败：{e}", dir.display()))?;
    for entry in rd {
        let entry = entry.map_err(|e| format!("遍历备份目录 {} 失败：{e}", dir.display()))?;
        let path = entry.path();
        if path.is_dir() {
            collect_files_prefixed(base, &path, prefix, out)?;
        } else if path.is_file() {
            if let Ok(rel) = path.strip_prefix(base) {
                let norm = format!("{prefix}/{}", rel.to_string_lossy().replace('\\', "/"));
                out.push((norm, path));
            }
        }
    }
    Ok(())
}

fn verify_sqlite_file(path: &Path, label: &str) -> Result<(), String> {
    let conn = rusqlite::Connection::open_with_flags(path, rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY)
        .map_err(|e| format!("打开待导入数据库 {label} 失败：{e}"))?;
    let quick_ok: String = conn
        .query_row("PRAGMA quick_check", [], |row| row.get(0))
        .map_err(|e| format!("数据库完整性自检失败（{label}）：{e}"))?;
    if !quick_ok.eq_ignore_ascii_case("ok") {
        return Err(format!("数据库已损坏（{label}）：{quick_ok}"));
    }
    Ok(())
}

fn collect_files(base: &Path, dir: &Path, out: &mut Vec<(String, PathBuf)>) -> Result<(), String> {
    let rd = fs::read_dir(dir)
        .map_err(|e| format!("读取备份目录 {} 失败：{e}", dir.display()))?;
    for entry in rd {
        let entry = entry.map_err(|e| format!("遍历备份目录 {} 失败：{e}", dir.display()))?;
        let path = entry.path();
        if path.is_dir() {
            collect_files(base, &path, out)?;
        } else if path.is_file() {
            if let Ok(rel) = path.strip_prefix(base) {
                let norm = rel.to_string_lossy().replace('\\', "/");
                out.push((norm, path));
            }
        }
    }
    Ok(())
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

struct SqliteSnapshot {
    bytes: Vec<u8>,
    schema_version: i32,
    identity_hash: String,
}

fn is_transient_db_file(rel: &str) -> bool {
    rel.ends_with("-wal")
        || rel.ends_with("-shm")
        || Path::new(rel)
            .file_name()
            .and_then(|s| s.to_str())
            .is_some_and(|n| n.starts_with(SNAP_TMP_PREFIX))
}

struct TempSnapGuard(PathBuf);
impl Drop for TempSnapGuard {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
        let _ = fs::remove_file(format!("{}-wal", self.0.display()));
        let _ = fs::remove_file(format!("{}-shm", self.0.display()));
    }
}

/// 原子一致性 SQLite 快照：使用 `VACUUM INTO` 合并全部 WAL 事务且不阻塞在线写入，
/// 快照临时文件落在源库同级可写目录（兼容 Android 无 `/data/local/tmp` 写权限），并用 RAII 守卫确保任意早退清理。
fn snapshot_sqlite_database(source: &Path) -> Result<SqliteSnapshot, String> {
    let fname = source
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("database.db");
    static SNAP_SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let snap_dir = source.parent().unwrap_or_else(|| Path::new("."));
    let snap_path = snap_dir.join(format!(
        "{SNAP_TMP_PREFIX}{}-{}-{}-{fname}",
        std::process::id(),
        now_epoch_ms(),
        SNAP_SEQ.fetch_add(1, Ordering::Relaxed)
    ));
    let _ = fs::remove_file(&snap_path);
    let _guard = TempSnapGuard(snap_path.clone());

    let src_conn = rusqlite::Connection::open_with_flags(
        source,
        rusqlite::OpenFlags::SQLITE_OPEN_READ_WRITE,
    )
    .map_err(|e| format!("打开数据库 {fname} 失败：{e}"))?;
    let _ = src_conn.busy_timeout(std::time::Duration::from_secs(5));
    let escaped = snap_path.to_string_lossy().replace('\'', "''");
    src_conn
        .execute_batch(&format!("VACUUM INTO '{escaped}';"))
        .map_err(|e| format!("生成数据库一致性快照 {fname} 失败：{e}"))?;
    drop(src_conn);

    let verify_conn = rusqlite::Connection::open_with_flags(
        &snap_path,
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .map_err(|e| format!("校验数据库快照 {fname} 失败：{e}"))?;
    let quick_ok: String = verify_conn
        .query_row("PRAGMA quick_check", [], |row| row.get(0))
        .map_err(|e| format!("执行 quick_check 失败（{fname}）：{e}"))?;
    if !quick_ok.eq_ignore_ascii_case("ok") {
        return Err(format!("数据库快照完整性校验失败：{fname} ({quick_ok})"));
    }
    let schema_version: i32 = verify_conn
        .query_row("PRAGMA user_version", [], |row| row.get(0))
        .unwrap_or(1);
    let identity_hash: String = verify_conn
        .query_row(
            "SELECT identity_hash FROM room_master_table LIMIT 1",
            [],
            |row| row.get(0),
        )
        .unwrap_or_default();
    drop(verify_conn);

    let bytes = fs::read(&snap_path)
        .map_err(|e| format!("读取数据库快照 {fname} 失败：{e}"))?;
    Ok(SqliteSnapshot {
        bytes,
        schema_version,
        identity_hash,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wal_uncheckpointed_rows_and_room_identity_survive_backup_roundtrip() {
        let base = std::env::temp_dir().join(format!("mio-backup-wal-test-{}", now_epoch_ms()));
        let db_dir = base.join("databases");
        fs::create_dir_all(&db_dir).unwrap();
        let db_path = db_dir.join("mio.db");

        // 保持 WAL 连接打开且不手动 checkpoint，模拟运行中实时写入状态
        let live_conn = rusqlite::Connection::open(&db_path).unwrap();
        live_conn
            .execute_batch(
                "PRAGMA journal_mode = WAL;
                 PRAGMA wal_autocheckpoint = 0;
                 PRAGMA user_version = 1;
                 CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
                 INSERT INTO room_master_table VALUES (42, '27d37e7596f1bcbfebbba75182f9e1e6');
                 CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT);
                 INSERT INTO kv VALUES ('wal_only', 'must_survive_export');",
            )
            .unwrap();

        let (zip_bytes, manifest) = BackupEngine::export(&base, "test-node").unwrap();
        assert_eq!(manifest.databases.len(), 1);
        assert_eq!(manifest.databases[0].name, "mio.db");
        assert_eq!(manifest.databases[0].schema_version, 1);
        assert_eq!(
            manifest.databases[0].identity_hash,
            "27d37e7596f1bcbfebbba75182f9e1e6"
        );

        let restored_dir = base.join("restored");
        BackupEngine::import(&zip_bytes, &restored_dir).unwrap();
        let check_conn = rusqlite::Connection::open(restored_dir.join("databases").join("mio.db")).unwrap();
        let val: String = check_conn
            .query_row("SELECT v FROM kv WHERE k = 'wal_only'", [], |r| r.get(0))
            .unwrap();
        assert_eq!(val, "must_survive_export");

        drop(check_conn);
        drop(live_conn);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn android_split_files_and_databases_dir_roundtrip() {
        let base = std::env::temp_dir().join(format!("mio-backup-android-split-{}", now_epoch_ms()));
        let files_dir = base.join("files");
        let db_dir = base.join("databases");
        fs::create_dir_all(files_dir.join("skills")).unwrap();
        fs::create_dir_all(&db_dir).unwrap();
        fs::write(files_dir.join("skills").join("hello.md"), "# Skill").unwrap();
        let conn = rusqlite::Connection::open(db_dir.join("mio.db")).unwrap();
        conn.execute_batch("CREATE TABLE t (x TEXT); INSERT INTO t VALUES ('ok');")
            .unwrap();
        drop(conn);

        let est = BackupEngine::estimate_with_db_dir(&files_dir, &db_dir);
        assert!(est.sections.iter().any(|s| s.name == "databases" && s.file_count == 1));
        assert!(est.sections.iter().any(|s| s.name == "skills" && s.file_count == 1));

        let (zip_bytes, manifest) =
            BackupEngine::export_with_db_dir(&files_dir, &db_dir, "AndroidTest", &AtomicBool::new(false))
                .unwrap();
        assert_eq!(manifest.databases.len(), 1);
        assert_eq!(manifest.databases[0].name, "mio.db");

        let dst_files = base.join("restored_files");
        let dst_dbs = base.join("restored_databases");
        BackupEngine::import_with_db_dir(&zip_bytes, &dst_files, &dst_dbs, &AtomicBool::new(false))
            .unwrap();
        assert_eq!(
            fs::read_to_string(dst_files.join("skills").join("hello.md")).unwrap(),
            "# Skill"
        );
        let check = rusqlite::Connection::open(dst_dbs.join("mio.db")).unwrap();
        let val: String = check.query_row("SELECT x FROM t", [], |r| r.get(0)).unwrap();
        assert_eq!(val, "ok");
        drop(check);
        // 验证数据库快照临时文件落地在源库目录且 RAII 守卫退出即清理，不遗留 .mio-backup-snap-*
        let leftovers: Vec<_> = fs::read_dir(&db_dir)
            .unwrap()
            .flatten()
            .filter(|e| e.file_name().to_string_lossy().starts_with(SNAP_TMP_PREFIX))
            .collect();
        assert!(leftovers.is_empty(), "temp snapshot leaked: {leftovers:?}");
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn import_rejects_zip_bomb_and_symlink_entries_and_accepts_normal_payload() {
        let base = std::env::temp_dir().join(format!("mio-backup-bomb-{}", now_epoch_ms()));
        let stage = base.join("stage");
        fs::create_dir_all(&stage).unwrap();

        let make_zip = |entry_name: &str, data: &[u8], symlink_target: Option<&str>| -> Vec<u8> {
            let manifest = DataBackupManifest {
                format_version: DATA_BACKUP_FORMAT_VERSION,
                app_version_name: "1.0".into(),
                app_version_code: 1,
                exported_at: 1,
                device: "t".into(),
                files_dir: "/tmp".into(),
                databases: vec![],
                sections: vec![],
                refs: BTreeMap::new(),
            };
            let mut buf = Cursor::new(Vec::new());
            {
                let mut z = ZipWriter::new(&mut buf);
                let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
                z.start_file(MANIFEST_NAME, opts).unwrap();
                z.write_all(&serde_json::to_vec(&manifest).unwrap()).unwrap();
                if let Some(target) = symlink_target {
                    z.add_symlink(entry_name, target, opts).unwrap();
                } else {
                    z.start_file(entry_name, opts).unwrap();
                    z.write_all(data).unwrap();
                }
                z.finish().unwrap();
            }
            buf.into_inner()
        };

        // 反例 1：高度压缩的 64 KiB 全零 payload 超过 4 KiB 解压上限必须拦截
        let bomb_zip = make_zip("skills/bomb.txt", &vec![0u8; 64 * 1024], None);
        let err = unpack_and_verify_with_limits(
            &bomb_zip,
            &base,
            &base.join("databases"),
            &stage,
            &AtomicBool::new(false),
            4 * 1024,
            8 * 1024,
        )
        .expect_err("zip bomb must be rejected");
        assert!(err.contains("ZIP 炸弹"), "unexpected error: {err}");

        // 反例 2：真实 ZIP 符号链接条目必须拒绝
        let sym_zip = make_zip("skills/evil_link", b"", Some("/etc/passwd"));
        let sym_err = unpack_and_verify_with_limits(
            &sym_zip,
            &base,
            &base.join("databases"),
            &stage,
            &AtomicBool::new(false),
            64 * 1024,
            64 * 1024,
        )
        .expect_err("symlink entry must be rejected");
        assert!(sym_err.contains("符号链接"), "unexpected error: {sym_err}");

        // 正例：普通文件在上限内正常通过
        let ok_zip = make_zip("skills/ok.md", b"hello world", None);
        let ok_files = unpack_and_verify_with_limits(
            &ok_zip,
            &base,
            &base.join("databases"),
            &stage,
            &AtomicBool::new(false),
            64 * 1024,
            64 * 1024,
        )
        .unwrap();
        assert_eq!(ok_files, vec!["skills/ok.md".to_string()]);

        let _ = fs::remove_dir_all(&base);
    }
}
