//! 纯标准无加密 ZIP v3 备份引擎（严格对齐 JVM `core/backup` 与提交 `bf24db05d`）：
//! 统一透明标准 ZIP（`manifest.json` 置首 + 流式落盘 + Zip-Bomb/软链防护 + `PRAGMA integrity_check` + 回滚日志）。

use crate::backup_restore::{
    self, feed_file_into_sha256, verify_sqlite_integrity,
};
use mio_model::{
    BackupDatabaseInfo, BackupSection, BackupSectionEstimate, DataBackupEstimate,
    DataBackupInspection, DataBackupManifest, DataBackupResult, DATA_BACKUP_FORMAT_VERSION,
};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{BufWriter, Cursor, Seek, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipWriter};

pub(crate) const MANIFEST_NAME: &str = "manifest.json";
pub(crate) const MAX_MANIFEST_BYTES: u64 = 2 * 1024 * 1024;
pub(crate) const MAX_BACKUP_ENTRIES: usize = 50_000;
pub(crate) const MAX_SINGLE_ENTRY_BYTES: u64 = 256 * 1024 * 1024;
pub(crate) const MAX_TOTAL_UNCOMPRESSED_BYTES: u64 = 1024 * 1024 * 1024;
const SNAP_TMP_PREFIX: &str = ".mio-backup-snap-";
const BACKUP_DIRS: &[&str] = &[
    "databases",
    "upload",
    "part_blobs",
    "skills",
    "plugins",
    "media",
    "avatars",
    "workspace-avatars",
    "backgrounds",
    "fonts",
    "pet_packs",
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

    /// 只读预览标准 ZIP 备份包 `manifest.json`（内存字节版）。
    pub fn inspect(zip_bytes: &[u8]) -> Result<DataBackupInspection, String> {
        backup_restore::inspect_reader(Cursor::new(zip_bytes))
    }

    /// 只读预览磁盘上的标准 ZIP 备份包（流式，不将整个 ZIP 载入内存）。
    pub fn inspect_file(zip_path: &Path) -> Result<DataBackupInspection, String> {
        backup_restore::inspect_file(zip_path)
    }

    /// 导出纯标准无加密 ZIP v3（内存版，供单测/小型数据便捷调用）。
    pub fn export(
        data_dir: &Path,
        device: &str,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        Self::export_cancellable(data_dir, device, &AtomicBool::new(false))
    }

    /// 可取消版 ZIP v3 导出（内存版）。
    pub fn export_cancellable(
        data_dir: &Path,
        device: &str,
        cancel: &AtomicBool,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        Self::export_with_db_dir(data_dir, &data_dir.join("databases"), device, cancel)
    }

    /// 支持分离 `databases_dir` 的 ZIP v3 导出（内存版）。
    pub fn export_with_db_dir(
        data_dir: &Path,
        databases_dir: &Path,
        device: &str,
        cancel: &AtomicBool,
    ) -> Result<(Vec<u8>, DataBackupManifest), String> {
        let mut cursor = Cursor::new(Vec::new());
        let manifest =
            export_to_writer_with_db_dir(data_dir, databases_dir, device, cancel, &mut cursor)?;
        Ok((cursor.into_inner(), manifest))
    }

    /// 流式导出 ZIP v3 至目标文件（逐文件 64 KiB 分块写入，零全包内存占用）。
    pub fn export_to_file_with_db_dir(
        data_dir: &Path,
        databases_dir: &Path,
        device: &str,
        cancel: &AtomicBool,
        out_path: &Path,
    ) -> Result<DataBackupManifest, String> {
        let file = File::create(out_path).map_err(|e| format!("创建备份导出文件失败：{e}"))?;
        let mut writer = BufWriter::with_capacity(64 * 1024, file);
        let res = export_to_writer_with_db_dir(data_dir, databases_dir, device, cancel, &mut writer);
        if res.is_err() {
            drop(writer);
            let _ = fs::remove_file(out_path);
        }
        res
    }

    /// 导入纯标准 ZIP v3 备份至 `target_dir`（内存字节版）。
    pub fn import(zip_bytes: &[u8], target_dir: &Path) -> Result<DataBackupResult, String> {
        Self::import_cancellable(zip_bytes, target_dir, &AtomicBool::new(false))
    }

    pub fn import_cancellable(
        zip_bytes: &[u8],
        target_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        Self::import_with_db_dir(zip_bytes, target_dir, &target_dir.join("databases"), cancel)
    }

    /// 在线安全导入（内存字节版）。
    pub fn stage_pending_import_with_db_dir(
        zip_bytes: &[u8],
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        backup_restore::stage_pending_import_reader_with_db_dir(
            Cursor::new(zip_bytes),
            target_dir,
            databases_dir,
            cancel,
        )
    }

    /// 在线安全导入（流式磁盘文件版，打破 64 MiB 内存限制，全程 64 KiB 流式校验解包）。
    pub fn stage_pending_import_file_with_db_dir(
        zip_path: &Path,
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        backup_restore::stage_pending_import_file_with_db_dir(
            zip_path,
            target_dir,
            databases_dir,
            cancel,
        )
    }

    /// 开库前调用：将 `.pending_restore/` 带回滚日志原子落盘并清理旧 WAL/SHM。
    pub fn apply_pending_restore_before_open(
        target_dir: &Path,
        databases_dir: &Path,
    ) -> Result<usize, String> {
        backup_restore::apply_pending_restore_before_open(target_dir, databases_dir)
    }

    /// 支持分离 `databases_dir` 与 JVM ZIP 布局的离线直写导入（内存字节版）。
    pub fn import_with_db_dir(
        zip_bytes: &[u8],
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        backup_restore::import_reader_with_db_dir(
            Cursor::new(zip_bytes),
            target_dir,
            databases_dir,
            cancel,
        )
    }

    /// 流式磁盘文件版离线导入。
    pub fn import_file_with_db_dir(
        zip_path: &Path,
        target_dir: &Path,
        databases_dir: &Path,
        cancel: &AtomicBool,
    ) -> Result<DataBackupResult, String> {
        backup_restore::import_file_with_db_dir(zip_path, target_dir, databases_dir, cancel)
    }
}

fn export_to_writer_with_db_dir<W: Write + Seek>(
    data_dir: &Path,
    databases_dir: &Path,
    device: &str,
    cancel: &AtomicBool,
    writer: W,
) -> Result<DataBackupManifest, String> {
    let mut section_groups: BTreeMap<String, Vec<(String, PathBuf)>> = BTreeMap::new();
    for dir_name in BACKUP_DIRS {
        if cancel.load(Ordering::Relaxed) {
            return Err("备份导出已取消。".to_string());
        }
        let mut collected = Vec::new();
        if *dir_name == "databases" {
            if databases_dir.is_dir() {
                collect_files_prefixed(databases_dir, databases_dir, "db", &mut collected)?;
            }
        } else {
            let full = data_dir.join(dir_name);
            if full.is_dir() {
                collect_files_prefixed(data_dir, &full, "files", &mut collected)?;
            }
        }
        for (rel, path) in collected {
            if is_transient_db_file(&rel) {
                continue;
            }
            let sec = classify_backup_section(&rel);
            section_groups.entry(sec).or_default().push((rel, path));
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
    for files in section_groups.values_mut() {
        files.sort_by(|a, b| a.0.cmp(&b.0));
    }

    let mut databases = Vec::new();
    let mut sections = Vec::new();
    let mut planned_entries: Vec<(String, PathBuf)> = Vec::new();
    let mut snap_guards: Vec<TempSnapGuard> = Vec::new();

    for (sec_name, files) in section_groups {
        let mut sec_hasher = Sha256::new();
        let mut sec_bytes = 0i64;
        let mut sec_count = 0i32;

        for (rel, path) in files {
            if cancel.load(Ordering::Relaxed) {
                return Err("备份导出已取消。".to_string());
            }
            let (source_path, db_meta) = if sec_name == "db" && rel.ends_with(".db") {
                let snap = snapshot_sqlite_database_to_file(&path)?;
                let snap_path = snap.path.clone();
                snap_guards.push(snap.guard);
                (snap_path, Some((snap.schema_version, snap.identity_hash)))
            } else {
                (path, None)
            };

            let mut file_hasher = Sha256::new();
            let file_len = feed_file_into_sha256(&source_path, &mut file_hasher)?;
            let file_sha = hex_lower(&file_hasher.finalize());

            // 使用标准流式 SectionHasher（与 JVM `SectionHasher` 完全字节对齐）
            sec_hasher.update(rel.as_bytes());
            sec_hasher.update([0u8]);
            sec_hasher.update(file_len.to_be_bytes());
            feed_file_into_sha256(&source_path, &mut sec_hasher)?;

            sec_bytes += file_len as i64;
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
                    bytes: file_len as i64,
                    sha256: file_sha,
                });
            }
            planned_entries.push((rel, source_path));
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

    let mut zip = ZipWriter::new(writer);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    zip.start_file(MANIFEST_NAME, opts)
        .map_err(|e| e.to_string())?;
    let manifest_json = serde_json::to_vec_pretty(&manifest).map_err(|e| e.to_string())?;
    zip.write_all(&manifest_json).map_err(|e| e.to_string())?;

    let mut copy_buf = [0u8; 64 * 1024];
    for (rel, src_path) in planned_entries {
        if cancel.load(Ordering::Relaxed) {
            return Err("备份导出已取消。".to_string());
        }
        zip.start_file(&rel, opts).map_err(|e| e.to_string())?;
        let mut src_file =
            File::open(&src_path).map_err(|e| format!("打开备份源文件 {rel} 失败：{e}"))?;
        loop {
            if cancel.load(Ordering::Relaxed) {
                return Err("备份导出已取消。".to_string());
            }
            let n = std::io::Read::read(&mut src_file, &mut copy_buf)
                .map_err(|e| format!("读取备份源文件 {rel} 失败：{e}"))?;
            if n == 0 {
                break;
            }
            zip.write_all(&copy_buf[..n]).map_err(|e| e.to_string())?;
        }
    }
    zip.finish().map_err(|e| e.to_string())?;
    drop(snap_guards);
    Ok(manifest)
}

pub(crate) fn classify_backup_section(rel: &str) -> String {
    if rel.starts_with("db/") {
        return "db".to_string();
    }
    if rel.starts_with("databases/") {
        return "databases".to_string();
    }
    if rel.starts_with("datastore/") {
        return "datastore".to_string();
    }
    if rel.starts_with("shared_prefs/") {
        return "shared_prefs".to_string();
    }
    if rel.starts_with("files/videos/works/") {
        return "files/videos/works".to_string();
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

pub(crate) fn resolve_restore_destination(
    target_dir: &Path,
    databases_dir: &Path,
    rel: &str,
) -> Result<PathBuf, String> {
    if let Some(rest) = rel
        .strip_prefix("databases/")
        .or_else(|| rel.strip_prefix("db/"))
    {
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

pub(crate) fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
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

pub(crate) fn hex_lower(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

pub(crate) fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

struct SqliteFileSnapshot {
    path: PathBuf,
    schema_version: i32,
    identity_hash: String,
    guard: TempSnapGuard,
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
/// 快照临时文件落在源库同级可写目录并用 `PRAGMA integrity_check` 全量校验，由 RAII 守卫在导出完毕后清理。
fn snapshot_sqlite_database_to_file(source: &Path) -> Result<SqliteFileSnapshot, String> {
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
    let guard = TempSnapGuard(snap_path.clone());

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
    verify_sqlite_integrity(&verify_conn, fname)?;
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

    Ok(SqliteFileSnapshot {
        path: snap_path,
        schema_version,
        identity_hash,
        guard,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::backup_restore::unpack_and_verify_with_limits;

    #[test]
    fn wal_uncheckpointed_rows_and_room_identity_survive_backup_roundtrip() {
        let base = std::env::temp_dir().join(format!("mio-backup-wal-test-{}", now_epoch_ms()));
        let db_dir = base.join("databases");
        fs::create_dir_all(&db_dir).unwrap();
        let db_path = db_dir.join("mio.db");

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
        let check_conn =
            rusqlite::Connection::open(restored_dir.join("databases").join("mio.db")).unwrap();
        let val: String = check_conn
            .query_row("SELECT v FROM kv WHERE k = 'wal_only'", [], |r| r.get(0))
            .unwrap();
        assert_eq!(val, "must_survive_export");

        drop(check_conn);
        drop(live_conn);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn android_split_files_and_databases_dir_roundtrip_and_pauses_restored_media_jobs() {
        let base =
            std::env::temp_dir().join(format!("mio-backup-android-split-{}", now_epoch_ms()));
        let files_dir = base.join("files");
        let db_dir = base.join("databases");
        fs::create_dir_all(files_dir.join("skills")).unwrap();
        fs::create_dir_all(files_dir.join("comfy-image-jobs")).unwrap();
        fs::create_dir_all(&db_dir).unwrap();
        fs::write(files_dir.join("skills").join("hello.md"), "# Skill").unwrap();
        fs::write(
            files_dir.join("comfy-image-jobs").join("j1.json"),
            r#"{"job":{"id":"j1","state":"生成中","detail":"running"}}"#,
        )
        .unwrap();
        let conn = rusqlite::Connection::open(db_dir.join("mio.db")).unwrap();
        conn.execute_batch(
            "CREATE TABLE t (x TEXT); INSERT INTO t VALUES ('ok');
             CREATE TABLE video_task (id TEXT PRIMARY KEY, remote_id TEXT NOT NULL, phase TEXT NOT NULL, detail TEXT NOT NULL, next_at INTEGER);
             INSERT INTO video_task VALUES ('v1', 'rem-1', 'RUNNING', 'in progress', 99999);",
        )
        .unwrap();
        drop(conn);

        let est = BackupEngine::estimate_with_db_dir(&files_dir, &db_dir);
        assert!(est.sections.iter().any(|s| s.name == "databases" && s.file_count == 1));
        assert!(est.sections.iter().any(|s| s.name == "skills" && s.file_count == 1));

        let zip_path = base.join("streamed.zip");
        let manifest = BackupEngine::export_to_file_with_db_dir(
            &files_dir,
            &db_dir,
            "AndroidTest",
            &AtomicBool::new(false),
            &zip_path,
        )
        .unwrap();
        assert_eq!(manifest.databases.len(), 1);
        assert_eq!(manifest.databases[0].name, "mio.db");

        let dst_files = base.join("restored_files");
        let dst_dbs = base.join("restored_databases");
        BackupEngine::import_file_with_db_dir(
            &zip_path,
            &dst_files,
            &dst_dbs,
            &AtomicBool::new(false),
        )
        .unwrap();
        assert_eq!(
            fs::read_to_string(dst_files.join("skills").join("hello.md")).unwrap(),
            "# Skill"
        );
        // 恢复后进行中媒体任务必须自动暂停防重复扣费
        let job_json: serde_json::Value = serde_json::from_str(
            &fs::read_to_string(dst_files.join("comfy-image-jobs").join("j1.json")).unwrap(),
        )
        .unwrap();
        assert_eq!(job_json["job"]["state"], "已暂停");
        let check = rusqlite::Connection::open(dst_dbs.join("mio.db")).unwrap();
        let (phase, next_at): (String, Option<i64>) = check
            .query_row(
                "SELECT phase, next_at FROM video_task WHERE id = 'v1'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .unwrap();
        assert_eq!(phase, "PAUSED");
        assert!(next_at.is_none());
        drop(check);

        let leftovers: Vec<_> = fs::read_dir(&db_dir)
            .unwrap()
            .flatten()
            .filter(|e| e.file_name().to_string_lossy().starts_with(SNAP_TMP_PREFIX))
            .collect();
        assert!(leftovers.is_empty(), "temp snapshot leaked: {leftovers:?}");
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn accepts_jvm_zip_with_empty_sections_and_nested_videos_works() {
        let base = std::env::temp_dir().join(format!("mio-backup-jvm-interop-{}", now_epoch_ms()));
        fs::create_dir_all(&base).unwrap();
        let video_rel = "files/videos/works/11111111-1111-1111-1111-111111111111.mp4";
        let video_bytes = b"fake-mp4-data";
        let mut vh = Sha256::new();
        vh.update(video_rel.as_bytes());
        vh.update([0u8]);
        vh.update((video_bytes.len() as u64).to_be_bytes());
        vh.update(video_bytes);
        let manifest = DataBackupManifest {
            format_version: DATA_BACKUP_FORMAT_VERSION,
            app_version_name: "1.0".into(),
            app_version_code: 1,
            exported_at: 1,
            device: "JVM".into(),
            files_dir: "/data/user/0/other".into(),
            databases: vec![],
            sections: vec![
                BackupSection {
                    name: "files/fonts".into(),
                    file_count: 0,
                    bytes: 0,
                    sha256: "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
                        .into(),
                },
                BackupSection {
                    name: "files/videos/works".into(),
                    file_count: 1,
                    bytes: video_bytes.len() as i64,
                    sha256: hex_lower(&vh.finalize()),
                },
            ],
            refs: BTreeMap::new(),
        };
        let mut buf = Cursor::new(Vec::new());
        {
            let mut z = ZipWriter::new(&mut buf);
            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
            z.start_file(MANIFEST_NAME, opts).unwrap();
            z.write_all(&serde_json::to_vec(&manifest).unwrap()).unwrap();
            z.start_file(video_rel, opts).unwrap();
            z.write_all(video_bytes).unwrap();
            z.finish().unwrap();
        }
        let dst = base.join("dst");
        BackupEngine::import(&buf.into_inner(), &dst).unwrap();
        assert_eq!(
            fs::read(dst.join("videos/works/11111111-1111-1111-1111-111111111111.mp4")).unwrap(),
            video_bytes
        );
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
                let opts =
                    SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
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
