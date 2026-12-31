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
    "todos",
    "workspaces",
    "containers",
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
                    let _ = collect_backup_database_files(databases_dir, "databases", &mut files);
                }
            } else {
                let full = data_dir.join(dir_name);
                if full.is_dir() {
                    let _ = collect_files_bounded(data_dir, &full, None, &mut files, 0);
                }
            }
            let filtered: Vec<_> = files
                .into_iter()
                .filter(|(rel, _)| !is_transient_db_file(rel))
                .collect();
            let mut bytes = 0i64;
            for (_, p) in &filtered {
                if let Ok(m) = fs::symlink_metadata(p) {
                    if !m.file_type().is_symlink() && m.is_file() {
                        bytes += m.len() as i64;
                    }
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
            if let Ok(m) = fs::symlink_metadata(&p) {
                if !m.file_type().is_symlink() && m.is_file() {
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
                collect_backup_database_files(databases_dir, "db", &mut collected)?;
            }
        } else {
            let full = data_dir.join(dir_name);
            if full.is_dir() {
                collect_files_bounded(data_dir, &full, Some("files"), &mut collected, 0)?;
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
        if let Ok(m) = fs::symlink_metadata(&p) {
            if !m.file_type().is_symlink() && m.is_file() {
                top_cfg.push(((*fname).to_string(), p));
            }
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
            let (source_path, db_meta) = if sec_name == "db" && rel.to_ascii_lowercase().ends_with(".db") {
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

fn is_excluded_host_auth_db_name(name: &str) -> bool {
    name.eq_ignore_ascii_case("auth.db")
}

/// 仅收集 `databases_dir` 直接下属的非软链 `*.db` 业务库文件，绝不递归（兼容旧布局 `databases_dir == data_dir`），
/// 并显式排除宿主机认证库 `auth.db`，杜绝备份泄露 `auth.db`/`server.json`/`no-backup/` 凭据与主密钥。
fn collect_backup_database_files(
    databases_dir: &Path,
    zip_prefix: &str,
    out: &mut Vec<(String, PathBuf)>,
) -> Result<(), String> {
    let entries = fs::read_dir(databases_dir).map_err(|e| e.to_string())?;
    for entry in entries.flatten() {
        let path = entry.path();
        let Ok(meta) = fs::symlink_metadata(&path) else {
            continue;
        };
        if meta.file_type().is_symlink() || !meta.is_file() {
            continue;
        }
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        if !name.to_ascii_lowercase().ends_with(".db") || name.eq_ignore_ascii_case(".db") {
            continue;
        }
        if is_excluded_host_auth_db_name(name) || is_transient_db_file(name) {
            continue;
        }
        out.push((format!("{zip_prefix}/{name}"), path));
    }
    Ok(())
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
    validate_backup_rel_path(rel)?;
    if let Some(rest) = rel
        .strip_prefix("databases/")
        .or_else(|| rel.strip_prefix("db/"))
    {
        if rest.contains('/')
            || !rest.to_ascii_lowercase().ends_with(".db")
            || rest.eq_ignore_ascii_case(".db")
        {
            return Err(format!("非法数据库备份路径（仅允许单层 *.db 文件）：{rel}"));
        }
        if is_excluded_host_auth_db_name(rest) {
            return Err(format!("禁止通过聊天备份覆盖宿主机认证数据库：{rel}"));
        }
        return safe_join(databases_dir, rest);
    }
    if let Some(rest) = rel.strip_prefix("datastore/") {
        if rest.contains('/') || !rest.ends_with(".preferences_pb") || rest == ".preferences_pb" {
            return Err(format!("非法 datastore 备份路径：{rel}"));
        }
        return safe_join(target_dir, rel);
    }
    if let Some(rest) = rel.strip_prefix("shared_prefs/") {
        if rest.contains('/') || !rest.ends_with(".xml") || rest == ".xml" {
            return Err(format!("非法 shared_prefs 备份路径：{rel}"));
        }
        return safe_join(target_dir, rel);
    }
    if let Some(rest) = rel.strip_prefix("files/") {
        if BACKUP_TOP_FILES.contains(&rest) {
            return safe_join(target_dir, rest);
        }
        if let Some((first_dir, _)) = rest.split_once('/') {
            if first_dir != "databases" && BACKUP_DIRS.contains(&first_dir) {
                return safe_join(target_dir, rest);
            }
        }
        return Err(format!("非法备份路径（不在恢复白名单中）：{rel}"));
    }
    if BACKUP_TOP_FILES.contains(&rel) {
        return safe_join(target_dir, rel);
    }
    if let Some((first_dir, _)) = rel.split_once('/') {
        if first_dir != "databases" && BACKUP_DIRS.contains(&first_dir) {
            return safe_join(target_dir, rel);
        }
    }
    Err(format!("非法备份路径（不在恢复白名单中）：{rel}"))
}

const MAX_BACKUP_COLLECT_DEPTH: usize = 64;

fn collect_files_bounded(
    base: &Path,
    dir: &Path,
    prefix: Option<&str>,
    out: &mut Vec<(String, PathBuf)>,
    depth: usize,
) -> Result<(), String> {
    if depth > MAX_BACKUP_COLLECT_DEPTH || out.len() >= MAX_BACKUP_ENTRIES {
        return Ok(());
    }
    if fs::symlink_metadata(dir)
        .map(|m| m.file_type().is_symlink())
        .unwrap_or(false)
    {
        return Ok(());
    }
    let rd = fs::read_dir(dir)
        .map_err(|e| format!("读取备份目录 {} 失败：{e}", dir.display()))?;
    for entry in rd {
        if out.len() >= MAX_BACKUP_ENTRIES {
            break;
        }
        let entry = entry.map_err(|e| format!("遍历备份目录 {} 失败：{e}", dir.display()))?;
        let ft = entry
            .file_type()
            .map_err(|e| format!("读取备份条目类型 {} 失败：{e}", entry.path().display()))?;
        if ft.is_symlink() {
            continue;
        }
        let path = entry.path();
        if ft.is_dir() {
            collect_files_bounded(base, &path, prefix, out, depth + 1)?;
        } else if ft.is_file() {
            if let Ok(rel) = path.strip_prefix(base) {
                let rel_slash = rel.to_string_lossy().replace('\\', "/");
                let norm = match prefix {
                    Some(p) => format!("{p}/{rel_slash}"),
                    None => rel_slash,
                };
                out.push((norm, path));
            }
        }
    }
    Ok(())
}

fn validate_backup_rel_path(rel: &str) -> Result<(), String> {
    if rel.is_empty()
        || rel.contains('\0')
        || rel.contains(':')
        || rel.contains('\\')
        || rel.starts_with('/')
        || rel.ends_with('/')
    {
        return Err(format!("非法备份路径（包含禁止字符或空段）：{rel}"));
    }
    for seg in rel.split('/') {
        if seg.is_empty() || seg == "." || seg == ".." {
            return Err(format!("非法备份路径（禁止空段或 ./..）：{rel}"));
        }
    }
    let lower = rel.to_ascii_lowercase();
    if lower.ends_with("-wal") || lower.ends_with("-shm") {
        return Err(format!("非法备份路径（禁止 WAL/SHM 旁路文件）：{rel}"));
    }
    Ok(())
}

pub(crate) fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
    validate_backup_rel_path(rel)?;
    let p = Path::new(rel);
    if p.is_absolute() {
        return Err(format!("非法备份路径（绝对路径）：{rel}"));
    }
    let mut out = root.to_path_buf();
    let mut count = 0usize;
    for comp in p.components() {
        match comp {
            Component::Normal(seg) => {
                out.push(seg);
                count += 1;
            }
            Component::CurDir => {
                return Err(format!("非法备份路径（禁止 . 路径段）：{rel}"));
            }
            _ => return Err(format!("非法备份路径（目录穿越）：{rel}")),
        }
    }
    if count == 0 {
        return Err(format!("非法备份路径（空路径）：{rel}"));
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

        let make_zip = |entry_name: &str,
                        data: &[u8],
                        symlink_target: Option<&str>,
                        include_section: bool|
         -> Vec<u8> {
            let sections = if include_section {
                let mut sh = Sha256::new();
                sh.update(entry_name.as_bytes());
                sh.update([0u8]);
                sh.update((data.len() as u64).to_be_bytes());
                sh.update(data);
                vec![BackupSection {
                    name: classify_backup_section(entry_name),
                    file_count: 1,
                    bytes: data.len() as i64,
                    sha256: hex_lower(&sh.finalize()),
                }]
            } else {
                vec![]
            };
            let manifest = DataBackupManifest {
                format_version: DATA_BACKUP_FORMAT_VERSION,
                app_version_name: "1.0".into(),
                app_version_code: 1,
                exported_at: 1,
                device: "t".into(),
                files_dir: "/tmp".into(),
                databases: vec![],
                sections,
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

        let bomb_zip = make_zip("skills/bomb.txt", &vec![0u8; 64 * 1024], None, true);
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

        let sym_zip = make_zip("skills/evil_link", b"", Some("/etc/passwd"), false);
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

        let ok_zip = make_zip("skills/ok.md", b"hello world", None, true);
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

    fn build_custom_zip(
        manifest: &DataBackupManifest,
        entries: &[(&str, &[u8])],
    ) -> Vec<u8> {
        let mut buf = Cursor::new(Vec::new());
        {
            let mut z = ZipWriter::new(&mut buf);
            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
            z.start_file(MANIFEST_NAME, opts).unwrap();
            z.write_all(&serde_json::to_vec(manifest).unwrap()).unwrap();
            for (name, bytes) in entries {
                z.start_file(*name, opts).unwrap();
                z.write_all(bytes).unwrap();
            }
            z.finish().unwrap();
        }
        buf.into_inner()
    }

    fn section_sha(entries: &[(&str, &[u8])]) -> String {
        let mut sorted = entries.to_vec();
        sorted.sort_by(|a, b| a.0.cmp(b.0));
        let mut h = Sha256::new();
        for (rel, data) in sorted {
            h.update(rel.as_bytes());
            h.update([0u8]);
            h.update((data.len() as u64).to_be_bytes());
            h.update(data);
        }
        hex_lower(&h.finalize())
    }

    #[test]
    fn restore_blocks_curdir_allowlist_bypass_unlisted_sections_and_missing_db_manifest() {
        let base = std::env::temp_dir().join(format!("mio-backup-sec-{}", now_epoch_ms()));
        fs::create_dir_all(&base).unwrap();
        let db_file = base.join("src_mio.db");
        {
            let conn = rusqlite::Connection::open(&db_file).unwrap();
            conn.execute_batch("CREATE TABLE t(x INT); INSERT INTO t VALUES (1);")
                .unwrap();
        }
        let db_bytes = fs::read(&db_file).unwrap();
        let db_sha = hex_lower(&Sha256::digest(&db_bytes));

        let base_manifest = |databases: Vec<BackupDatabaseInfo>, sections: Vec<BackupSection>| {
            DataBackupManifest {
                format_version: DATA_BACKUP_FORMAT_VERSION,
                app_version_name: "1.0".into(),
                app_version_code: 1,
                exported_at: 1,
                device: "t".into(),
                files_dir: "/tmp".into(),
                databases,
                sections,
                refs: BTreeMap::new(),
            }
        };

        // 1. 反例：db/./mio.db 必须被 safe_join / CurDir 检查拦截
        let curdir_zip = build_custom_zip(
            &base_manifest(
                vec![BackupDatabaseInfo {
                    name: "mio.db".into(),
                    schema_version: 1,
                    identity_hash: String::new(),
                    bytes: db_bytes.len() as i64,
                    sha256: db_sha.clone(),
                }],
                vec![BackupSection {
                    name: "db".into(),
                    file_count: 1,
                    bytes: db_bytes.len() as i64,
                    sha256: section_sha(&[("db/./mio.db", &db_bytes)]),
                }],
            ),
            &[("db/./mio.db", &db_bytes)],
        );
        assert!(BackupEngine::import(&curdir_zip, &base.join("d1")).is_err());

        // 2. 反例：敏感文件覆写（server.json / trusted_workspace_hooks.json / no-backup / .pending_restore / -wal）
        for forbidden in [
            "server.json",
            "files/server.json",
            "trusted_workspace_hooks.json",
            "files/trusted_workspace_hooks.json",
            "no-backup/api_key.key",
            "files/no-backup/api_key.key",
            ".pending_restore/ready.json",
            "db/mio.db-wal",
            "db/mio.db-shm",
            "skills/a:stream.md",
        ] {
            let payload = b"pwned";
            let z = build_custom_zip(
                &base_manifest(
                    vec![],
                    vec![BackupSection {
                        name: classify_backup_section(forbidden),
                        file_count: 1,
                        bytes: payload.len() as i64,
                        sha256: section_sha(&[(forbidden, payload)]),
                    }],
                ),
                &[(forbidden, payload)],
            );
            let err = BackupEngine::import(&z, &base.join("d_forbid"))
                .expect_err(&format!("forbidden path must be rejected: {forbidden}"));
            assert!(
                err.contains("非法"),
                "unexpected error for {forbidden}: {err}"
            );
        }

        // 3. 反例：未登记分段 / 空 manifest.sections 必须拦截
        let empty_sec_zip = build_custom_zip(
            &base_manifest(vec![], vec![]),
            &[("skills/sneaky.md", b"sneaky")],
        );
        let err_unlisted = BackupEngine::import(&empty_sec_zip, &base.join("d2"))
            .expect_err("empty manifest.sections must reject unlisted files");
        assert!(err_unlisted.contains("未校验分段"), "got: {err_unlisted}");

        // 4. 反例：非空分段的 sha256 为空必须拦截
        let empty_sha_zip = build_custom_zip(
            &base_manifest(
                vec![],
                vec![BackupSection {
                    name: "skills".into(),
                    file_count: 1,
                    bytes: 6,
                    sha256: String::new(),
                }],
            ),
            &[("skills/sneaky.md", b"sneaky")],
        );
        assert!(BackupEngine::import(&empty_sha_zip, &base.join("d3")).is_err());

        // 5. 反例：.db 文件未在 manifest.databases 中登记（即使段哈希匹配）必须拦截
        let missing_db_manifest = build_custom_zip(
            &base_manifest(
                vec![],
                vec![BackupSection {
                    name: "db".into(),
                    file_count: 1,
                    bytes: db_bytes.len() as i64,
                    sha256: section_sha(&[("db/mio.db", &db_bytes)]),
                }],
            ),
            &[("db/mio.db", &db_bytes)],
        );
        let err_db = BackupEngine::import(&missing_db_manifest, &base.join("d4"))
            .expect_err("unlisted .db must be rejected");
        assert!(err_db.contains("manifest.databases"), "got: {err_db}");

        // 6. 反例：不同 ZIP 路径映射到同一目标路径（files/skills/a.md 与 skills/a.md）必须判重拦截
        let dup_dest_zip = build_custom_zip(
            &base_manifest(
                vec![],
                vec![
                    BackupSection {
                        name: "files/skills".into(),
                        file_count: 1,
                        bytes: 1,
                        sha256: section_sha(&[("files/skills/a.md", b"1")]),
                    },
                    BackupSection {
                        name: "skills".into(),
                        file_count: 1,
                        bytes: 1,
                        sha256: section_sha(&[("skills/a.md", b"2")]),
                    },
                ],
            ),
            &[("files/skills/a.md", b"1"), ("skills/a.md", b"2")],
        );
        let err_dup = BackupEngine::import(&dup_dest_zip, &base.join("d5"))
            .expect_err("colliding restore destination must be rejected");
        assert!(err_dup.contains("冲突") || err_dup.contains("重复"), "got: {err_dup}");

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn rollback_preserves_original_wal_and_shm_sidecars_on_mid_restore_failure() {
        let base = std::env::temp_dir().join(format!("mio-backup-wal-rb-{}", now_epoch_ms()));
        let target = base.join("target");
        let db_dir = target.join("databases");
        let stage = base.join("stage");
        fs::create_dir_all(&db_dir).unwrap();
        fs::create_dir_all(stage.join("db")).unwrap();

        let orig_db = db_dir.join("mio.db");
        let orig_wal = PathBuf::from(format!("{}-wal", orig_db.display()));
        let orig_shm = PathBuf::from(format!("{}-shm", orig_db.display()));
        fs::write(&orig_db, b"ORIG-DB-MAIN").unwrap();
        fs::write(&orig_wal, b"UNCHECKPOINTED-WAL-DATA").unwrap();
        fs::write(&orig_shm, b"ORIG-SHM-INDEX").unwrap();

        // stage 有 db/mio.db，但故意缺失第二个文件 skills/missing.md 以触发中途失败回滚
        fs::write(stage.join("db").join("mio.db"), b"NEW-DB-DATA").unwrap();
        let rels = vec!["db/mio.db".to_string(), "skills/missing.md".to_string()];
        let err = crate::backup_restore::apply_staged_files_with_rollback(
            &stage, &target, &db_dir, &rels,
        )
        .expect_err("missing second staged file must trigger rollback");
        assert!(err.contains("已回滚"), "unexpected error: {err}");
        assert_eq!(fs::read(&orig_db).unwrap(), b"ORIG-DB-MAIN");
        assert_eq!(fs::read(&orig_wal).unwrap(), b"UNCHECKPOINTED-WAL-DATA");
        assert_eq!(fs::read(&orig_shm).unwrap(), b"ORIG-SHM-INDEX");

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn export_skips_symlinks_and_symlink_directory_loops() {
        let base = std::env::temp_dir().join(format!("mio-backup-sym-{}", now_epoch_ms()));
        let data = base.join("data");
        let skills = data.join("skills");
        let outside = base.join("outside_secret.txt");
        fs::create_dir_all(&skills).unwrap();
        fs::write(skills.join("legit.md"), "ok-content").unwrap();
        fs::write(&outside, "top-secret-key").unwrap();

        #[cfg(windows)]
        let sym_file_res = std::os::windows::fs::symlink_file(&outside, skills.join("link.md"));
        #[cfg(unix)]
        let sym_file_res = std::os::unix::fs::symlink(&outside, skills.join("link.md"));

        #[cfg(windows)]
        let sym_dir_res = std::os::windows::fs::symlink_dir(&data, skills.join("loop_dir"));
        #[cfg(unix)]
        let sym_dir_res = std::os::unix::fs::symlink(&data, skills.join("loop_dir"));

        if sym_file_res.is_err() || sym_dir_res.is_err() {
            // 若受限于无符号链接权限（极少数非 Developer Mode 环境），至少验证正常文件可导出
            let (_bytes, manifest) = BackupEngine::export(&data, "sym-test").unwrap();
            assert_eq!(manifest.sections.len(), 1);
            let _ = fs::remove_dir_all(&base);
            return;
        }

        let (zip_bytes, manifest) = BackupEngine::export(&data, "sym-test")
            .expect("export must skip symlink loop without recursing or following");
        assert_eq!(manifest.sections.len(), 1);
        assert_eq!(manifest.sections[0].file_count, 1);

        let mut archive = zip::ZipArchive::new(Cursor::new(zip_bytes)).unwrap();
        let names: Vec<String> = (0..archive.len())
            .map(|i| archive.by_index(i).unwrap().name().unwrap().to_string())
            .collect();
        assert!(names.contains(&"files/skills/legit.md".to_string()));
        assert!(!names.iter().any(|n| n.contains("link.md") || n.contains("loop_dir")));

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn restore_pauses_map_format_creation_tasks_and_does_not_follow_existing_dst_symlink() {
        let base = std::env::temp_dir().join(format!("mio-backup-p2-{}", now_epoch_ms()));
        let src_data = base.join("src_data");
        let dst_data = base.join("dst_data");
        let outside = base.join("outside_untouched.txt");
        fs::create_dir_all(src_data.join("skills")).unwrap();
        fs::create_dir_all(dst_data.join("skills")).unwrap();
        fs::write(&outside, "ORIGINAL_OUTSIDE_SECRET").unwrap();

        // 1. Rust CreationService 的对象映射格式 creation_tasks.json（running 必须转为 paused，completed 保持不变）
        let tasks_map = serde_json::json!({
            "t-run": {
                "taskId": "t-run",
                "kind": "comfy",
                "status": "running",
                "prompt": "a blue fox",
                "error": null,
                "createdAt": 1,
                "updatedAt": 1
            },
            "t-done": {
                "taskId": "t-done",
                "kind": "image",
                "status": "completed",
                "prompt": "done",
                "error": null,
                "createdAt": 1,
                "updatedAt": 2
            }
        });
        fs::write(
            src_data.join("creation_tasks.json"),
            serde_json::to_vec_pretty(&tasks_map).unwrap(),
        )
        .unwrap();
        fs::write(src_data.join("skills").join("note.md"), "RESTORED_SKILL").unwrap();

        // 2. 在目标路径预先放置指向外部文件的符号链接，验证恢复绝不跟随符号链接覆写外部文件
        let dst_link = dst_data.join("skills").join("note.md");
        #[cfg(windows)]
        let sym_created = std::os::windows::fs::symlink_file(&outside, &dst_link).is_ok();
        #[cfg(unix)]
        let sym_created = std::os::unix::fs::symlink(&outside, &dst_link).is_ok();

        let (zip_bytes, _manifest) = BackupEngine::export(&src_data, "p2-test").unwrap();
        BackupEngine::import(&zip_bytes, &dst_data).unwrap();

        // 校验 map 格式 creation_tasks.json 的 running 任务已暂停，completed 保持不变
        let restored_tasks: serde_json::Value = serde_json::from_str(
            &fs::read_to_string(dst_data.join("creation_tasks.json")).unwrap(),
        )
        .unwrap();
        assert_eq!(restored_tasks["t-run"]["status"], "paused");
        assert!(restored_tasks["t-run"]["error"]
            .as_str()
            .unwrap_or("")
            .contains("暂停"));
        assert_eq!(restored_tasks["t-done"]["status"], "completed");

        // 校验目标文件已被普通文件替换，且外部符号链接目标原封不动
        assert_eq!(fs::read_to_string(&dst_link).unwrap(), "RESTORED_SKILL");
        if sym_created {
            assert!(
                !fs::symlink_metadata(&dst_link)
                    .unwrap()
                    .file_type()
                    .is_symlink(),
                "restored destination must be a regular file, not a symlink"
            );
            assert_eq!(
                fs::read_to_string(&outside).unwrap(),
                "ORIGINAL_OUTSIDE_SECRET",
                "restore must never follow a pre-existing symlink at dst"
            );
        }

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn backup_excludes_auth_db_and_host_secrets_even_when_databases_dir_equals_data_dir() {
        let base = std::env::temp_dir().join(format!("mio-backup-auth-iso-{}", now_epoch_ms()));
        fs::create_dir_all(base.join("no-backup")).unwrap();
        let mio_db_path = base.join("mio.db");
        let conn = rusqlite::Connection::open(&mio_db_path).unwrap();
        conn.execute("CREATE TABLE t (id INTEGER PRIMARY KEY)", [])
            .unwrap();
        drop(conn);
        fs::write(base.join("auth.db"), b"TOP_SECRET_AUTH_DB").unwrap();
        fs::write(base.join("server.json"), b"{\"token\":\"secret\"}").unwrap();
        fs::write(base.join("no-backup").join("api_key.key"), b"MASTER_KEY").unwrap();

        let est = BackupEngine::estimate_with_db_dir(&base, &base);
        let db_sec = est.sections.iter().find(|s| s.name == "databases").unwrap();
        assert_eq!(db_sec.file_count, 1, "only mio.db must be estimated");

        let zip_path = base.join("out.zip");
        let cancel = AtomicBool::new(false);
        let manifest =
            BackupEngine::export_to_file_with_db_dir(&base, &base, "test", &cancel, &zip_path)
                .unwrap();
        assert_eq!(manifest.databases.len(), 1);
        assert_eq!(manifest.databases[0].name, "mio.db");
        let mut archive = zip::ZipArchive::new(File::open(&zip_path).unwrap()).unwrap();
        let entry_names: Vec<String> = (0..archive.len())
            .map(|i| archive.by_index(i).unwrap().name().unwrap().into_owned())
            .collect();
        assert!(entry_names.iter().any(|n| n == "db/mio.db"));
        assert!(!entry_names.iter().any(|n| n.to_ascii_lowercase().contains("auth.db")));
        assert!(!entry_names.iter().any(|n| n.contains("server.json")));
        assert!(!entry_names.iter().any(|n| n.contains("api_key.key")));

        // Restore MUST reject auth.db overwrite attempts under both db/ and databases/ (case-insensitive)
        let err_lower = resolve_restore_destination(&base, &base, "db/auth.db").unwrap_err();
        let err_upper = resolve_restore_destination(&base, &base, "databases/AUTH.DB").unwrap_err();
        assert!(err_lower.contains("宿主机认证数据库"), "got: {err_lower}");
        assert!(err_upper.contains("宿主机认证数据库"), "got: {err_upper}");
        assert!(resolve_restore_destination(&base, &base, "db/mio.db").is_ok());
        assert!(resolve_restore_destination(&base, &base, "db/Custom.DB").is_ok());

        // Uppercase .DB file must also snapshot into manifest.databases and survive restore routing
        let upper_db = base.join("Custom.DB");
        let conn2 = rusqlite::Connection::open(&upper_db).unwrap();
        conn2.execute("CREATE TABLE u (id INTEGER PRIMARY KEY)", []).unwrap();
        drop(conn2);
        let zip_upper = base.join("out_upper.zip");
        let manifest_upper =
            BackupEngine::export_to_file_with_db_dir(&base, &base, "test", &cancel, &zip_upper)
                .unwrap();
        assert!(manifest_upper.databases.iter().any(|d| d.name == "Custom.DB"));

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn backup_includes_todos_directory_on_estimate_and_export() {
        let base = std::env::temp_dir().join(format!("mio-backup-todos-{}", now_epoch_ms()));
        fs::create_dir_all(base.join("todos")).unwrap();
        fs::write(
            base.join("todos").join("s1.json"),
            b"[{\"content\":\"fix\",\"status\":\"done\"}]",
        )
        .unwrap();

        let est = BackupEngine::estimate_with_db_dir(&base, &base);
        let todos_sec = est.sections.iter().find(|s| s.name == "todos").unwrap();
        assert_eq!(todos_sec.file_count, 1);

        let zip_path = base.join("todos.zip");
        let cancel = AtomicBool::new(false);
        BackupEngine::export_to_file_with_db_dir(&base, &base, "test", &cancel, &zip_path).unwrap();
        let mut archive = zip::ZipArchive::new(File::open(&zip_path).unwrap()).unwrap();
        let entry_names: Vec<String> = (0..archive.len())
            .map(|i| archive.by_index(i).unwrap().name().unwrap().into_owned())
            .collect();
        assert!(entry_names.iter().any(|n| n == "files/todos/s1.json"));

        let _ = fs::remove_dir_all(&base);
    }
}
