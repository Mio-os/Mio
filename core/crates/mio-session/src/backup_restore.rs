//! ZIP v3 备份流式预览、校验解包（Zip-Bomb + 软链 + `PRAGMA integrity_check`）、
//! 恢复后媒体任务暂停与原子回滚日志实现（与 JVM `core/backup` 双向互通）。

use crate::backup::{
    classify_backup_section, hex_lower, now_epoch_ms, resolve_restore_destination, safe_join,
    MANIFEST_NAME, MAX_BACKUP_ENTRIES, MAX_MANIFEST_BYTES, MAX_SINGLE_ENTRY_BYTES,
    MAX_TOTAL_UNCOMPRESSED_BYTES,
};
use mio_model::{
    DataBackupInspection, DataBackupManifest, DataBackupResult, DATA_BACKUP_FORMAT_VERSION,
};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashSet};
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Seek, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use zip::ZipArchive;

/// 空内容的标准 SHA-256（JVM `SectionHasher` 对 `fileCount == 0` 空段写入此值）。
const EMPTY_SHA256: &str = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

pub(crate) fn inspect_reader<R: Read + Seek>(reader: R) -> Result<DataBackupInspection, String> {
    let mut archive =
        ZipArchive::new(reader).map_err(|e| format!("不是有效的标准 ZIP 备份包：{e}"))?;
    if archive.is_empty() {
        return Err("备份包为空。".to_string());
    }
    let manifest: DataBackupManifest = {
        let first = archive.by_index(0).map_err(|e| e.to_string())?;
        let first_name = first.name().map_err(|e| format!("读取 ZIP 条目名称失败：{e}"))?;
        if first_name.as_ref() != MANIFEST_NAME {
            return Err("备份格式错误：manifest.json 必须是第一个 ZIP 条目。".to_string());
        }
        let mut raw = Vec::new();
        first
            .take(MAX_MANIFEST_BYTES.saturating_add(1))
            .read_to_end(&mut raw)
            .map_err(|e| e.to_string())?;
        if raw.len() as u64 > MAX_MANIFEST_BYTES {
            return Err("manifest.json 超过安全大小上限。".to_string());
        }
        serde_json::from_slice(&raw).map_err(|e| format!("manifest.json 解析失败：{e}"))?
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

pub(crate) fn inspect_file(zip_path: &Path) -> Result<DataBackupInspection, String> {
    let file = File::open(zip_path).map_err(|e| format!("打开备份文件失败：{e}"))?;
    inspect_reader(BufReader::new(file))
}

pub(crate) fn stage_pending_import_file_with_db_dir(
    zip_path: &Path,
    target_dir: &Path,
    databases_dir: &Path,
    cancel: &AtomicBool,
) -> Result<DataBackupResult, String> {
    let file = File::open(zip_path).map_err(|e| format!("打开待导入备份文件失败：{e}"))?;
    stage_pending_import_reader_with_db_dir(BufReader::new(file), target_dir, databases_dir, cancel)
}

pub(crate) fn stage_pending_import_reader_with_db_dir<R: Read + Seek>(
    reader: R,
    target_dir: &Path,
    databases_dir: &Path,
    cancel: &AtomicBool,
) -> Result<DataBackupResult, String> {
    let pending_root = target_dir.join(".pending_restore");
    let payload_dir = pending_root.join("payload");
    let _ = fs::remove_dir_all(&pending_root);
    fs::create_dir_all(&payload_dir).map_err(|e| format!("创建待恢复暂存目录失败：{e}"))?;
    let staged = match unpack_and_verify_reader(
        reader,
        target_dir,
        databases_dir,
        &payload_dir,
        cancel,
        MAX_SINGLE_ENTRY_BYTES,
        MAX_TOTAL_UNCOMPRESSED_BYTES,
    ) {
        Ok(list) => list,
        Err(e) => {
            let _ = fs::remove_dir_all(&pending_root);
            return Err(e);
        }
    };
    if let Err(e) = pause_restored_media_jobs_in_stage(&payload_dir) {
        let _ = fs::remove_dir_all(&pending_root);
        return Err(e);
    }
    let ready_json = serde_json::to_vec(&staged).map_err(|e| e.to_string())?;
    let ready_tmp = pending_root.join("ready.json.tmp");
    let ready_target = pending_root.join("ready.json");
    if let Err(e) = fs::write(&ready_tmp, &ready_json).and_then(|()| fs::rename(&ready_tmp, &ready_target)) {
        let _ = fs::remove_file(&ready_tmp);
        let _ = fs::remove_dir_all(&pending_root);
        return Err(format!("写入待恢复标记失败：{e}"));
    }
    Ok(DataBackupResult::NeedsRestart {
        message: Some(format!(
            "已完成全量校验并暂存 {} 个备份文件（未触碰在线数据库），重启后将自动原子恢复",
            staged.len()
        )),
    })
}

pub(crate) fn apply_pending_restore_before_open(
    target_dir: &Path,
    databases_dir: &Path,
) -> Result<usize, String> {
    let pending_root = target_dir.join(".pending_restore");
    let ready_file = pending_root.join("ready.json");
    if !ready_file.is_file() {
        return Ok(0);
    }
    const MAX_READY_MANIFEST_BYTES: u64 = 4 * 1024 * 1024;
    let payload_dir = pending_root.join("payload");
    let ready_f = File::open(&ready_file).map_err(|e| format!("读取待恢复清单失败：{e}"))?;
    let mut raw = Vec::new();
    ready_f
        .take(MAX_READY_MANIFEST_BYTES + 1)
        .read_to_end(&mut raw)
        .map_err(|e| format!("读取待恢复清单失败：{e}"))?;
    if (raw.len() as u64) > MAX_READY_MANIFEST_BYTES {
        return Err("待恢复清单超过 4 MiB 安全上限，已拒绝加载".to_string());
    }
    let rel_paths: Vec<String> =
        serde_json::from_slice(&raw).map_err(|e| format!("解析待恢复清单失败：{e}"))?;
    let count = apply_staged_files_with_rollback(&payload_dir, target_dir, databases_dir, &rel_paths)?;
    let _ = fs::remove_dir_all(&pending_root);
    Ok(count)
}

pub(crate) fn import_file_with_db_dir(
    zip_path: &Path,
    target_dir: &Path,
    databases_dir: &Path,
    cancel: &AtomicBool,
) -> Result<DataBackupResult, String> {
    let file = File::open(zip_path).map_err(|e| format!("打开备份文件失败：{e}"))?;
    import_reader_with_db_dir(BufReader::new(file), target_dir, databases_dir, cancel)
}

pub(crate) fn import_reader_with_db_dir<R: Read + Seek>(
    reader: R,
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
        let staged_rel_paths = unpack_and_verify_reader(
            reader,
            target_dir,
            databases_dir,
            &stage_dir,
            cancel,
            MAX_SINGLE_ENTRY_BYTES,
            MAX_TOTAL_UNCOMPRESSED_BYTES,
        )?;
        pause_restored_media_jobs_in_stage(&stage_dir)?;
        apply_staged_files_with_rollback(&stage_dir, target_dir, databases_dir, &staged_rel_paths)
    })();

    let _ = fs::remove_dir_all(&stage_dir);
    let restored = outcome?;
    Ok(DataBackupResult::NeedsRestart {
        message: Some(format!(
            "已完成校验并恢复（共还原 {restored} 个文件，已清理旧 WAL），请重启服务使新数据生效"
        )),
    })
}

#[cfg(test)]
pub(crate) fn unpack_and_verify_with_limits(
    zip_bytes: &[u8],
    target_dir: &Path,
    databases_dir: &Path,
    stage_dir: &Path,
    cancel: &AtomicBool,
    max_entry_bytes: u64,
    max_total_bytes: u64,
) -> Result<Vec<String>, String> {
    unpack_and_verify_reader(
        std::io::Cursor::new(zip_bytes),
        target_dir,
        databases_dir,
        stage_dir,
        cancel,
        max_entry_bytes,
        max_total_bytes,
    )
}

pub(crate) fn unpack_and_verify_reader<R: Read + Seek>(
    mut reader: R,
    target_dir: &Path,
    databases_dir: &Path,
    stage_dir: &Path,
    cancel: &AtomicBool,
    max_entry_bytes: u64,
    max_total_bytes: u64,
) -> Result<Vec<String>, String> {
    let inspection = inspect_reader(&mut reader)?;
    reader
        .seek(std::io::SeekFrom::Start(0))
        .map_err(|e| format!("重置备份流位置失败：{e}"))?;

    let expected_db_hashes: BTreeMap<String, String> = inspection
        .manifest
        .databases
        .iter()
        .map(|d| (d.name.clone(), d.sha256.clone()))
        .collect();

    let mut archive =
        ZipArchive::new(reader).map_err(|e| format!("打开 ZIP 备份包失败：{e}"))?;
    if archive.len() > MAX_BACKUP_ENTRIES {
        return Err(format!(
            "备份包条目数过多（{} > {}），疑似 ZIP 炸弹，已拒绝导入。",
            archive.len(),
            MAX_BACKUP_ENTRIES
        ));
    }

    let mut seen_names: HashSet<String> = HashSet::new();
    let mut seen_stage_dests: HashSet<String> = HashSet::new();
    let mut seen_restore_dests: HashSet<String> = HashSet::new();
    let mut verified_dbs: HashSet<String> = HashSet::new();
    let mut staged_rel_paths: Vec<String> = Vec::new();
    let mut section_entries: BTreeMap<String, Vec<(String, String, u64, PathBuf)>> =
        BTreeMap::new();
    let mut total_uncompressed: u64 = 0;

    for idx in 1..archive.len() {
        if cancel.load(Ordering::Relaxed) {
            return Err("备份导入已取消。".to_string());
        }
        let mut entry = archive.by_index(idx).map_err(|e| e.to_string())?;
        let raw_name = entry
            .name()
            .map_err(|e| format!("读取备份条目名称失败：{e}"))?
            .replace('\\', "/");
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
        if !seen_names.insert(raw_name.clone()) {
            return Err(format!("备份包含重复条目：{raw_name}"));
        }

        let stage_dest = safe_join(stage_dir, &raw_name)?;
        let restore_dest = resolve_restore_destination(target_dir, databases_dir, &raw_name)?;
        if !seen_stage_dests.insert(norm_dest_key(&stage_dest))
            || !seen_restore_dests.insert(norm_dest_key(&restore_dest))
        {
            return Err(format!("备份包含目标路径冲突的重复条目：{raw_name}"));
        }
        if let Some(parent) = stage_dest.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }

        let remaining_total = max_total_bytes.saturating_sub(total_uncompressed);
        let read_cap = max_entry_bytes.min(remaining_total);
        let (written, file_sha) =
            stream_entry_to_file(&mut entry, &stage_dest, read_cap, cancel).map_err(|e| {
                if e == "EXCEEDED_LIMIT" {
                    format!(
                        "备份解压体积超过安全上限（条目 {raw_name} 超出单文件 {max_entry_bytes} / 总量 {max_total_bytes} 字节），疑似 ZIP 炸弹，已拒绝导入。"
                    )
                } else {
                    e
                }
            })?;
        total_uncompressed = total_uncompressed.saturating_add(written);

        if let Some(fname) = raw_name
            .strip_prefix("databases/")
            .or_else(|| raw_name.strip_prefix("db/"))
        {
            let Some(want) = expected_db_hashes.get(fname).map(|s| s.trim()) else {
                return Err(format!(
                    "备份包含未在 manifest.databases 中登记的数据库文件：{raw_name}"
                ));
            };
            if want.is_empty() {
                return Err(format!(
                    "manifest.databases 缺少数据库 SHA-256 校验值：{raw_name}"
                ));
            }
            if !file_sha.eq_ignore_ascii_case(want) {
                return Err(format!("数据库文件校验失败（SHA-256 不匹配）：{raw_name}"));
            }
            verify_sqlite_file(&stage_dest, &raw_name)?;
            verified_dbs.insert(fname.to_string());
        }

        let sec_name = classify_backup_section(&raw_name);
        section_entries
            .entry(sec_name)
            .or_default()
            .push((raw_name.clone(), file_sha, written, stage_dest));
        staged_rel_paths.push(raw_name);
    }

    for db in &inspection.manifest.databases {
        if !verified_dbs.contains(&db.name) {
            return Err(format!("备份缺失 manifest.databases 声明的数据库：{}", db.name));
        }
    }
    verify_section_hashes(&inspection.manifest.sections, &mut section_entries)?;
    Ok(staged_rel_paths)
}

fn norm_dest_key(path: &Path) -> String {
    path.to_string_lossy()
        .replace('\\', "/")
        .to_ascii_lowercase()
}

fn stream_entry_to_file<R: Read>(
    entry: &mut R,
    dest: &Path,
    read_cap: u64,
    cancel: &AtomicBool,
) -> Result<(u64, String), String> {
    let out_file = File::create(dest).map_err(|e| e.to_string())?;
    let mut writer = BufWriter::with_capacity(64 * 1024, out_file);
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    let mut written: u64 = 0;

    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("备份导入已取消。".to_string());
        }
        let n = entry.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        written = written.saturating_add(n as u64);
        if written > read_cap {
            drop(writer);
            let _ = fs::remove_file(dest);
            return Err("EXCEEDED_LIMIT".to_string());
        }
        hasher.update(&buf[..n]);
        writer.write_all(&buf[..n]).map_err(|e| e.to_string())?;
    }
    writer.flush().map_err(|e| e.to_string())?;
    Ok((written, hex_lower(&hasher.finalize())))
}

fn verify_section_hashes(
    expected_sections: &[mio_model::BackupSection],
    section_entries: &mut BTreeMap<String, Vec<(String, String, u64, PathBuf)>>,
) -> Result<(), String> {
    let mut seen_sections: HashSet<&str> = HashSet::new();
    for sec in expected_sections {
        if !seen_sections.insert(sec.name.as_str()) {
            return Err(format!("manifest.sections 包含重复分段声明：{}", sec.name));
        }
        let want_sha = sec.sha256.trim();
        let entries = section_entries.remove(&sec.name).unwrap_or_default();
        if entries.is_empty() {
            if sec.file_count == 0
                && (want_sha.is_empty() || want_sha.eq_ignore_ascii_case(EMPTY_SHA256))
            {
                continue;
            }
            return Err(format!("备份分段缺失：{}", sec.name));
        }
        if want_sha.is_empty() {
            return Err(format!(
                "备份分段缺少完整性校验哈希（sha256 为空）：{}",
                sec.name
            ));
        }
        let mut sorted = entries;
        sorted.sort_by(|a, b| a.0.cmp(&b.0));

        // 1. 先按 JVM/标准流式 `SectionHasher` 复算（支持任意大文件零全量读内存）
        let mut std_hasher = Sha256::new();
        for (rel, _, size, staged_path) in &sorted {
            std_hasher.update(rel.as_bytes());
            std_hasher.update([0u8]);
            std_hasher.update(size.to_be_bytes());
            feed_file_into_sha256(staged_path, &mut std_hasher)?;
        }
        let got_std = hex_lower(&std_hasher.finalize());
        if got_std.eq_ignore_ascii_case(want_sha) {
            continue;
        }

        // 2. 兼容旧版 Rust `rel + file_sha` 分段哈希算法
        let mut legacy_hasher = Sha256::new();
        for (rel, fsha, _, _) in &sorted {
            legacy_hasher.update(rel.as_bytes());
            legacy_hasher.update(fsha.as_bytes());
        }
        let got_legacy = hex_lower(&legacy_hasher.finalize());
        if !got_legacy.eq_ignore_ascii_case(want_sha) {
            return Err(format!(
                "备份分段完整性校验失败（SHA-256 不匹配）：{}",
                sec.name
            ));
        }
    }
    if !section_entries.is_empty() {
        let unlisted: Vec<String> = section_entries.keys().cloned().collect();
        return Err(format!(
            "备份包含未在 manifest.sections 中声明的未校验分段：{}",
            unlisted.join(", ")
        ));
    }
    Ok(())
}

pub(crate) fn feed_file_into_sha256(path: &Path, hasher: &mut Sha256) -> Result<u64, String> {
    let mut file = File::open(path).map_err(|e| format!("读取文件 {} 失败：{e}", path.display()))?;
    let mut buf = [0u8; 64 * 1024];
    let mut total: u64 = 0;
    loop {
        let n = file
            .read(&mut buf)
            .map_err(|e| format!("读取文件 {} 失败：{e}", path.display()))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total = total.saturating_add(n as u64);
    }
    Ok(total)
}

/// 严格使用 `PRAGMA integrity_check`（含索引与外键页一致性校验，而非跳过索引的 `quick_check`）。
pub(crate) fn verify_sqlite_integrity(conn: &rusqlite::Connection, label: &str) -> Result<(), String> {
    let mut stmt = conn
        .prepare("PRAGMA integrity_check")
        .map_err(|e| format!("数据库完整性自检失败（{label}）：{e}"))?;
    let rows: Vec<String> = stmt
        .query_map([], |row| row.get::<_, String>(0))
        .map_err(|e| format!("执行 integrity_check 失败（{label}）：{e}"))?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| format!("读取 integrity_check 结果失败（{label}）：{e}"))?;
    if rows.len() != 1 || !rows[0].eq_ignore_ascii_case("ok") {
        let preview = rows.into_iter().take(5).collect::<Vec<_>>().join("; ");
        return Err(format!("数据库已损坏（{label}）：{preview}"));
    }
    Ok(())
}

pub(crate) fn verify_sqlite_file(path: &Path, label: &str) -> Result<(), String> {
    let conn =
        rusqlite::Connection::open_with_flags(path, rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY)
            .map_err(|e| format!("打开待导入数据库 {label} 失败：{e}"))?;
    verify_sqlite_integrity(&conn, label)
}

/// 暂停已暂存备份中的进行中视频与 ComfyUI 图像任务，防止重启恢复后对上游计费接口重复扣费。
pub(crate) fn pause_restored_media_jobs_in_stage(stage_dir: &Path) -> Result<(), String> {
    for db_rel in ["db/mio.db", "databases/mio.db"] {
        let db_path = stage_dir.join(db_rel);
        if db_path.is_file() {
            pause_restored_videos_db(&db_path)?;
        }
    }
    for jobs_rel in ["files/comfy-image-jobs", "comfy-image-jobs"] {
        let jobs_dir = stage_dir.join(jobs_rel);
        if jobs_dir.is_dir() {
            pause_restored_comfy_jobs_dir(&jobs_dir)?;
        }
    }
    for tasks_rel in ["creation_tasks.json", "files/creation_tasks.json"] {
        let tasks_file = stage_dir.join(tasks_rel);
        if tasks_file.is_file() {
            pause_restored_creation_tasks_json(&tasks_file)?;
        }
    }
    Ok(())
}

fn pause_restored_videos_db(db_path: &Path) -> Result<(), String> {
    let conn = rusqlite::Connection::open(db_path)
        .map_err(|e| format!("打开暂存 mio.db 暂停视频任务失败：{e}"))?;
    let has_table: bool = conn
        .query_row(
            "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='video_task')",
            [],
            |r| r.get(0),
        )
        .unwrap_or(false);
    if has_table {
        let _ = conn.execute_batch("PRAGMA journal_mode = DELETE;");
        conn.execute(
            "UPDATE video_task
             SET next_at = NULL,
                 phase = CASE WHEN remote_id = '' THEN 'UNKNOWN' ELSE 'PAUSED' END,
                 detail = CASE WHEN remote_id = '' THEN '从备份恢复，请核对服务商记录' ELSE '从备份恢复，可继续查询原任务' END
             WHERE phase IN ('PENDING','SUBMITTING','QUEUED','RUNNING','DOWNLOADING','PAUSED')",
            [],
        )
        .map_err(|e| format!("暂停恢复的视频任务失败：{e}"))?;
    }
    drop(conn);
    let _ = fs::remove_file(format!("{}-wal", db_path.display()));
    let _ = fs::remove_file(format!("{}-shm", db_path.display()));
    Ok(())
}

fn pause_restored_comfy_jobs_dir(dir: &Path) -> Result<(), String> {
    let Ok(rd) = fs::read_dir(dir) else {
        return Ok(());
    };
    for entry in rd.flatten() {
        let path = entry.path();
        if !mio_model::path_has_ext_ignore_ascii_case(&path, "json") {
            continue;
        }
        let Ok(raw) = fs::read_to_string(&path) else {
            continue;
        };
        let Ok(mut val) = serde_json::from_str::<serde_json::Value>(&raw) else {
            continue;
        };
        let mut changed = false;
        if let Some(job) = val.get_mut("job").and_then(|v| v.as_object_mut()) {
            if let Some(st) = job.get("state").and_then(|v| v.as_str()) {
                if matches!(st, "待提交" | "生成中" | "PENDING" | "RUNNING" | "QUEUED") {
                    job.insert("state".into(), serde_json::Value::String("已暂停".into()));
                    job.insert(
                        "detail".into(),
                        serde_json::Value::String("从备份恢复，可手动继续".into()),
                    );
                    changed = true;
                }
            }
        }
        if changed {
            let _ = fs::write(
                &path,
                serde_json::to_vec(&val).unwrap_or_else(|_| raw.into_bytes()),
            );
        }
    }
    Ok(())
}

fn is_active_creation_state(raw: &str) -> bool {
    matches!(
        raw.trim().to_ascii_uppercase().as_str(),
        "待提交" | "生成中" | "PENDING" | "SUBMITTING" | "RUNNING" | "QUEUED" | "DOWNLOADING"
    )
}

fn pause_creation_task_object(obj: &mut serde_json::Map<String, serde_json::Value>) -> bool {
    let mut changed = false;
    if let Some(st) = obj.get("state").and_then(|v| v.as_str()) {
        if is_active_creation_state(st) {
            obj.insert("state".into(), serde_json::Value::String("已暂停".into()));
            obj.insert(
                "detail".into(),
                serde_json::Value::String("从备份恢复，可手动继续".into()),
            );
            changed = true;
        }
    }
    if let Some(st) = obj.get("status").and_then(|v| v.as_str()) {
        if is_active_creation_state(st) {
            obj.insert("status".into(), serde_json::Value::String("paused".into()));
            obj.insert(
                "error".into(),
                serde_json::Value::String("从备份恢复，已暂停避免重复扣费".into()),
            );
            changed = true;
        }
    }
    changed
}

fn pause_restored_creation_tasks_json(path: &Path) -> Result<(), String> {
    let Ok(raw) = fs::read_to_string(path) else {
        return Ok(());
    };
    let Ok(mut val) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return Ok(());
    };
    let mut changed = false;
    match &mut val {
        serde_json::Value::Array(arr) => {
            for item in arr {
                if let Some(obj) = item.as_object_mut() {
                    if pause_creation_task_object(obj) {
                        changed = true;
                    }
                }
            }
        }
        serde_json::Value::Object(map) => {
            for item in map.values_mut() {
                if let Some(obj) = item.as_object_mut() {
                    if pause_creation_task_object(obj) {
                        changed = true;
                    }
                }
            }
        }
        _ => {}
    }
    if changed {
        let _ = fs::write(
            path,
            serde_json::to_vec_pretty(&val).unwrap_or_else(|_| raw.into_bytes()),
        );
    }
    Ok(())
}

enum RollbackRecord {
    RestoredOriginal { dst: PathBuf, backup: PathBuf },
    CreatedNew { dst: PathBuf },
}

/// 带回滚日志的原子覆盖落盘：覆写任一文件前先将原文件备份至 `.mio-restore-rollback-*`，
/// 若中途发生 I/O 失败则自动按逆序完整回滚至恢复前状态，防止半残状态损坏数据目录。
pub(crate) fn apply_staged_files_with_rollback(
    stage_dir: &Path,
    target_dir: &Path,
    databases_dir: &Path,
    rel_paths: &[String],
) -> Result<usize, String> {
    static RB_SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let rollback_dir = target_dir.join(format!(
        ".mio-restore-rollback-{}-{}-{}",
        std::process::id(),
        now_epoch_ms(),
        RB_SEQ.fetch_add(1, Ordering::Relaxed)
    ));
    fs::create_dir_all(target_dir).map_err(|e| format!("创建恢复目标目录失败：{e}"))?;
    fs::create_dir_all(databases_dir).map_err(|e| format!("创建恢复数据库目录失败：{e}"))?;
    let canon_target = fs::canonicalize(target_dir)
        .map_err(|e| format!("规范化恢复目标目录失败：{e}"))?;
    let canon_dbs = fs::canonicalize(databases_dir)
        .map_err(|e| format!("规范化恢复数据库目录失败：{e}"))?;
    fs::create_dir_all(&rollback_dir).map_err(|e| format!("创建恢复回滚日志目录失败：{e}"))?;

    let mut journal: Vec<RollbackRecord> = Vec::with_capacity(rel_paths.len());
    let apply_res = (|| -> Result<usize, String> {
        for (idx, rel) in rel_paths.iter().enumerate() {
            let src = safe_join(stage_dir, rel)?;
            let dst = resolve_restore_destination(target_dir, databases_dir, rel)?;
            let is_db_rel = rel.starts_with("databases/") || rel.starts_with("db/");
            let expected_root = if is_db_rel { &canon_dbs } else { &canon_target };
            if let Some(parent) = dst.parent() {
                // 先对最近已存在祖先目录校验包含关系，防止借助既有符号链接在 expected_root 外新建空目录
                let mut probe = parent;
                while !probe.exists() {
                    let Some(up) = probe.parent() else { break };
                    probe = up;
                }
                if probe.exists() {
                    let canon_probe = fs::canonicalize(probe)
                        .map_err(|e| format!("校验恢复目标祖先目录 {rel} 失败：{e}"))?;
                    if !canon_probe.starts_with(expected_root) {
                        return Err(format!(
                            "安全拦截：恢复目标父目录包含越界符号链接，拒绝写入：{rel}"
                        ));
                    }
                }
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                let canon_parent = fs::canonicalize(parent)
                    .map_err(|e| format!("校验恢复目标父目录 {rel} 失败：{e}"))?;
                if !canon_parent.starts_with(expected_root) {
                    return Err(format!(
                        "安全拦截：恢复目标父目录包含越界符号链接，拒绝写入：{rel}"
                    ));
                }
            }
            match fs::symlink_metadata(&dst) {
                Ok(meta) if meta.file_type().is_symlink() => {
                    // 严禁在复制暂存文件时跟随目标路径上已有符号链接覆盖外部文件
                    fs::remove_file(&dst)
                        .map_err(|e| format!("移除目标路径已有符号链接 {rel} 失败：{e}"))?;
                    journal.push(RollbackRecord::CreatedNew { dst: dst.clone() });
                }
                Ok(_) => {
                    let bak = rollback_dir.join(format!("bak_{idx}"));
                    fs::copy(&dst, &bak)
                        .map_err(|e| format!("备份原文件 {rel} 至回滚区失败：{e}"))?;
                    journal.push(RollbackRecord::RestoredOriginal {
                        dst: dst.clone(),
                        backup: bak,
                    });
                }
                Err(_) => {
                    journal.push(RollbackRecord::CreatedNew { dst: dst.clone() });
                }
            }
            if rel.to_ascii_lowercase().ends_with(".db") {
                for suffix in ["-wal", "-shm"] {
                    let sidecar = PathBuf::from(format!("{}{suffix}", dst.display()));
                    match fs::symlink_metadata(&sidecar) {
                        Ok(meta) if meta.file_type().is_symlink() => {
                            fs::remove_file(&sidecar).map_err(|e| {
                                format!("移除数据库旁路符号链接 {rel}{suffix} 失败：{e}")
                            })?;
                        }
                        Ok(_) => {
                            let bak = rollback_dir.join(format!("bak_{idx}{suffix}"));
                            fs::copy(&sidecar, &bak).map_err(|e| {
                                format!("备份原数据库旁路文件 {rel}{suffix} 至回滚区失败：{e}")
                            })?;
                            journal.push(RollbackRecord::RestoredOriginal {
                                dst: sidecar.clone(),
                                backup: bak,
                            });
                            fs::remove_file(&sidecar).map_err(|e| {
                                format!("清理旧数据库旁路文件 {rel}{suffix} 失败：{e}")
                            })?;
                        }
                        Err(_) => {}
                    }
                }
            }
            fs::copy(&src, &dst).map_err(|e| format!("应用恢复文件 {rel} 失败：{e}"))?;
        }
        Ok(rel_paths.len())
    })();

    match apply_res {
        Ok(count) => {
            let _ = fs::remove_dir_all(&rollback_dir);
            Ok(count)
        }
        Err(err) => {
            for rec in journal.into_iter().rev() {
                match rec {
                    RollbackRecord::RestoredOriginal { dst, backup } => {
                        let _ = fs::copy(&backup, &dst);
                    }
                    RollbackRecord::CreatedNew { dst } => {
                        let _ = fs::remove_file(&dst);
                    }
                }
            }
            let _ = fs::remove_dir_all(&rollback_dir);
            Err(format!("恢复中断并已回滚到恢复前状态：{err}"))
        }
    }
}
