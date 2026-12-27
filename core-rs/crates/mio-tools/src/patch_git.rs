//! 工作区补丁与导出：`workenv_apply_patch`（支持 Unified Diff 与 `*** Begin Patch` 多文件原子应用、
//! 跨 UID 特权文件桥回退与零脏写回滚）与工作区 ZIP 打包导出（20MB 护栏）。

use crate::patch_parser::{apply_hunks, parse_any_patch, FilePatch};
use crate::platform::PrivilegedFileBackend;
use crate::registry::{resolve_safe_path, Tool, ToolCallContext, ToolResult};
use crate::workenv_priv::{
    active_privileged, is_protected_delete_root, is_protected_delete_root_for_ctx,
    resolve_tool_path,
};
use async_trait::async_trait;
use ignore::WalkBuilder;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::fs;
use std::io::{Cursor, ErrorKind, Read};
use std::path::{Path, PathBuf};
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

const MAX_EXPORT_ZIP_BYTES: u64 = 20 * 1024 * 1024;
const MAX_EXPORT_ZIP_FILES: usize = 10_000;
const MAX_EXPORT_ZIP_DEPTH: usize = 32;
const MAX_PATCH_FILE_BYTES: usize = 2 * 1024 * 1024;

/// 有界读取本地待打补丁文本文件（≤2 MiB）：先查 metadata 长度再流式 `.take(MAX + 1)`，防超大文件或 TOCTOU 涨盘导致 OOM。
fn read_bounded_patch_text(path: &Path, display: &str) -> Result<String, String> {
    let file = fs::File::open(path).map_err(|e| format!("读取 {display} 失败（{}）：{e}", path.display()))?;
    if let Ok(meta) = file.metadata() {
        if meta.len() > MAX_PATCH_FILE_BYTES as u64 {
            return Err(format!("文件 {display} 超过 2MB 补丁上限，拒绝处理。"));
        }
    }
    let mut buf = Vec::new();
    file.take((MAX_PATCH_FILE_BYTES + 1) as u64)
        .read_to_end(&mut buf)
        .map_err(|e| format!("读取 {display} 失败（{}）：{e}", path.display()))?;
    if buf.len() > MAX_PATCH_FILE_BYTES {
        return Err(format!("文件 {display} 超过 2MB 补丁上限，拒绝处理。"));
    }
    String::from_utf8(buf)
        .map_err(|_| format!("文件 {display} 不是有效 UTF-8 文本，无法应用补丁。"))
}

/// 有界读取本地原始字节（用于回滚备份，≤2 MiB）：区分文件不存在（`Ok(None)`）与超大/不可读（`Err`），防回滚误删原文件。
fn read_bounded_backup_bytes(path: &Path) -> Result<Option<Vec<u8>>, String> {
    let file = match fs::File::open(path) {
        Ok(f) => f,
        Err(e) if e.kind() == ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(format!("备份文件 {} 失败：{e}", path.display())),
    };
    if let Ok(meta) = file.metadata() {
        if meta.len() > MAX_PATCH_FILE_BYTES as u64 {
            return Err(format!("目标文件 {} 超过 2MB 补丁上限，拒绝覆盖/删除。", path.display()));
        }
    }
    let mut buf = Vec::new();
    file.take((MAX_PATCH_FILE_BYTES + 1) as u64)
        .read_to_end(&mut buf)
        .map_err(|e| format!("备份文件 {} 失败：{e}", path.display()))?;
    if buf.len() > MAX_PATCH_FILE_BYTES {
        return Err(format!("目标文件 {} 超过 2MB 补丁上限，拒绝覆盖/删除。", path.display()));
    }
    Ok(Some(buf))
}

enum PlannedWrite {
    Write(PathBuf, String),
    MoveWrite {
        src: PathBuf,
        dst: PathBuf,
        content: String,
    },
    Delete(PathBuf),
}

struct PatchBackup {
    path: PathBuf,
    prev: Option<Vec<u8>>,
    via_priv: bool,
}

/// 多文件原子补丁工具：兼容标准 Unified Diff 与 `*** Begin Patch`，全量内存校验后原子落盘并支持特权通道回退与回滚。
pub struct WorkEnvApplyPatchTool;

#[async_trait]
impl Tool for WorkEnvApplyPatchTool {
    fn name(&self) -> &str {
        "workenv_apply_patch"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "将标准 Unified Diff 或 `*** Begin Patch`（支持多文件新增/修改/移动/删除）原子应用到工作区；任一 hunk 上下文不匹配或写入失败时整批回滚拒绝。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "patch": {
                        "type": "string",
                        "description": "标准 unified diff（--- a/...、+++ b/...、@@ -x,y +a,b @@）或 `*** Begin Patch` 补丁文本"
                    }
                },
                "required": ["patch"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        args.get("patch")
            .and_then(Value::as_str)
            .map(crate::approval_format::summarize_patch_files)
            .unwrap_or_else(|| "应用工作区补丁".to_string())
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = args
            .get("patch")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 patch。");
        };
        match apply_patch_with_ctx(ctx, raw).await {
            Ok(summary) => ToolResult::ok(summary),
            Err(e) => ToolResult::err(format!("应用补丁失败（已保持工作区原状）：{e}")),
        }
    }
}

/// 同步便捷入口（本地工作区直写，无特权回退）。
pub fn apply_unified_patch_atomic(workspace_root: &Path, raw: &str) -> Result<String, String> {
    let file_patches = parse_any_patch(raw)?;
    if file_patches.is_empty() {
        return Err("未解析到任何有效的文件补丁块（需要 --- / +++ 与 @@ hunk，或 *** Begin Patch）。".into());
    }
    let mut virtual_fs: HashMap<PathBuf, Option<String>> = HashMap::new();
    let mut plans: Vec<(String, PlannedWrite)> = Vec::with_capacity(file_patches.len());
    for fp in file_patches {
        plans.push(plan_single_patch_sync(workspace_root, fp, &mut virtual_fs)?);
    }
    commit_plans_sync(plans)
}

async fn apply_patch_with_ctx(ctx: &ToolCallContext, raw: &str) -> Result<String, String> {
    let file_patches = parse_any_patch(raw)?;
    if file_patches.is_empty() {
        return Err("未解析到任何有效的文件补丁块（需要 --- / +++ 与 @@ hunk，或 *** Begin Patch）。".into());
    }
    let priv_fs = active_privileged(ctx);
    let mut virtual_fs: HashMap<PathBuf, Option<String>> = HashMap::new();
    let mut plans: Vec<(String, PlannedWrite)> = Vec::with_capacity(file_patches.len());

    // 阶段 1：全量内存校验与演算（维护虚拟叠加态，支持同文件连续补丁/移动后修改），绝不提前改写磁盘
    for fp in file_patches {
        let is_delete = fp.new_path.is_none();
        let is_create = fp.old_path.is_none();
        let is_move =
            !is_delete && !is_create && fp.old_path.as_deref() != fp.new_path.as_deref();
        let src_rel = fp
            .old_path
            .as_deref()
            .or(fp.new_path.as_deref())
            .ok_or_else(|| "补丁缺少文件路径。".to_string())?;
        let dst_rel = fp.new_path.as_deref().unwrap_or(src_rel);
        let src_resolved = resolve_tool_path(ctx, src_rel)?;
        let dst_resolved = resolve_tool_path(ctx, dst_rel)?;

        if is_delete {
            if is_protected_delete_root_for_ctx(&src_resolved, ctx) {
                return Err(format!("拒绝删除受保护目录/根路径：{src_rel}"));
            }
            let original = match virtual_fs.get(&src_resolved) {
                Some(Some(cached)) => cached.clone(),
                Some(None) => return Err(format!("待删除文件 {src_rel} 已在前序补丁中被删除。")),
                None => read_text_with_priv(&src_resolved, src_rel, priv_fs.as_deref()).await?,
            };
            if !fp.hunks.is_empty() {
                let _ = apply_hunks(&original, &fp.hunks, src_rel)?;
            }
            virtual_fs.insert(src_resolved.clone(), None);
            plans.push((format!("D {src_rel}"), PlannedWrite::Delete(src_resolved)));
        } else if is_create {
            let next = apply_hunks("", &fp.hunks, dst_rel)?;
            if next.len() > MAX_PATCH_FILE_BYTES {
                return Err(format!("补丁产物 {dst_rel} 超过单文件 2MB 上限。"));
            }
            virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
            plans.push((
                format!("A {dst_rel}"),
                PlannedWrite::Write(dst_resolved, next),
            ));
        } else {
            let original = match virtual_fs.get(&src_resolved) {
                Some(Some(cached)) => cached.clone(),
                Some(None) => return Err(format!("源文件 {src_rel} 已在前序补丁中被删除。")),
                None => read_text_with_priv(&src_resolved, src_rel, priv_fs.as_deref()).await?,
            };
            let next = apply_hunks(&original, &fp.hunks, src_rel)?;
            if next.len() > MAX_PATCH_FILE_BYTES {
                return Err(format!("补丁产物 {dst_rel} 超过单文件 2MB 上限。"));
            }
            if is_move {
                if is_protected_delete_root_for_ctx(&src_resolved, ctx) {
                    return Err(format!("拒绝移走受保护目录/根路径：{src_rel}"));
                }
                virtual_fs.insert(src_resolved.clone(), None);
                virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
                plans.push((
                    format!("R {src_rel} -> {dst_rel}"),
                    PlannedWrite::MoveWrite {
                        src: src_resolved,
                        dst: dst_resolved,
                        content: next,
                    },
                ));
            } else {
                virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
                plans.push((
                    format!("M {dst_rel}"),
                    PlannedWrite::Write(dst_resolved, next),
                ));
            }
        }
    }

    // 阶段 2：按原始字节备份原内容并落盘，任一失败立即按原通道回滚
    let mut backups: Vec<PatchBackup> = Vec::with_capacity(plans.len() * 2);
    let mut report = Vec::with_capacity(plans.len());
    let mut used_priv_any = false;

    for (label, action) in plans {
        match action {
            PlannedWrite::Write(path, content) => {
                let (prev, _) = match read_optional_bytes_with_priv(&path, priv_fs.as_deref()).await
                {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                let via_priv = match write_text_with_priv(&path, &content, priv_fs.as_deref()).await
                {
                    Ok(p) => p,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                used_priv_any |= via_priv;
                backups.push(PatchBackup {
                    path,
                    prev,
                    via_priv,
                });
            }
            PlannedWrite::MoveWrite { src, dst, content } => {
                let (prev_dst, _) =
                    match read_optional_bytes_with_priv(&dst, priv_fs.as_deref()).await {
                        Ok(v) => v,
                        Err(e) => {
                            rollback_backups_async(&backups, priv_fs.as_deref()).await;
                            return Err(e);
                        }
                    };
                let dst_priv = match write_text_with_priv(&dst, &content, priv_fs.as_deref()).await
                {
                    Ok(p) => p,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                used_priv_any |= dst_priv;
                backups.push(PatchBackup {
                    path: dst,
                    prev: prev_dst,
                    via_priv: dst_priv,
                });
                let (prev_src, _) =
                    match read_optional_bytes_with_priv(&src, priv_fs.as_deref()).await {
                        Ok(v) => v,
                        Err(e) => {
                            rollback_backups_async(&backups, priv_fs.as_deref()).await;
                            return Err(e);
                        }
                    };
                let src_priv = match delete_file_with_priv(&src, priv_fs.as_deref()).await {
                    Ok(p) => p,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                used_priv_any |= src_priv;
                backups.push(PatchBackup {
                    path: src,
                    prev: prev_src,
                    via_priv: src_priv,
                });
            }
            PlannedWrite::Delete(path) => {
                let (prev, _) = match read_optional_bytes_with_priv(&path, priv_fs.as_deref()).await
                {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                let via_priv = match delete_file_with_priv(&path, priv_fs.as_deref()).await {
                    Ok(p) => p,
                    Err(e) => {
                        rollback_backups_async(&backups, priv_fs.as_deref()).await;
                        return Err(e);
                    }
                };
                used_priv_any |= via_priv;
                backups.push(PatchBackup {
                    path,
                    prev,
                    via_priv,
                });
            }
        }
        report.push(label);
    }

    let suffix = if used_priv_any { "（含特权通道）" } else { "" };
    Ok(format!(
        "已原子应用 {} 处文件补丁{suffix}：\n{}",
        report.len(),
        report.join("\n")
    ))
}

async fn read_text_with_priv(
    path: &Path,
    display: &str,
    priv_fs: Option<&dyn PrivilegedFileBackend>,
) -> Result<String, String> {
    match read_bounded_patch_text(path, display) {
        Ok(s) => Ok(s),
        Err(local_err) => {
            if local_err.contains("超过 2MB 补丁上限") || local_err.contains("不是有效 UTF-8 文本") {
                return Err(local_err);
            }
            if let Some(backend) = priv_fs {
                let path_str = path.to_string_lossy();
                let (bytes, total) = backend
                    .read_bytes(&path_str, MAX_PATCH_FILE_BYTES)
                    .await
                    .map_err(|pe| format!("读取 {display} 失败（本地：{local_err}；特权通道：{pe}）"))?;
                if total > MAX_PATCH_FILE_BYTES as u64 || bytes.len() as u64 != total {
                    return Err(format!("文件 {display} 超过 2MB 补丁上限，拒绝处理。"));
                }
                return String::from_utf8(bytes)
                    .map_err(|_| format!("文件 {display} 不是有效 UTF-8 文本，无法应用补丁。"));
            }
            Err(local_err)
        }
    }
}

async fn read_optional_bytes_with_priv(
    path: &Path,
    priv_fs: Option<&dyn PrivilegedFileBackend>,
) -> Result<(Option<Vec<u8>>, bool), String> {
    match read_bounded_backup_bytes(path) {
        Ok(Some(bytes)) => Ok((Some(bytes), false)),
        Ok(None) => {
            if let Some(backend) = priv_fs {
                if let Ok((bytes, total)) = backend
                    .read_bytes(&path.to_string_lossy(), MAX_PATCH_FILE_BYTES)
                    .await
                {
                    if total > MAX_PATCH_FILE_BYTES as u64 || bytes.len() as u64 != total {
                        return Err(format!(
                            "目标文件 {} 超过 2MB 补丁上限，拒绝覆盖/删除。",
                            path.display()
                        ));
                    }
                    return Ok((Some(bytes), true));
                }
            }
            Ok((None, false))
        }
        Err(local_err) => {
            if local_err.contains("超过 2MB 补丁上限") {
                return Err(local_err);
            }
            if let Some(backend) = priv_fs {
                match backend
                    .read_bytes(&path.to_string_lossy(), MAX_PATCH_FILE_BYTES)
                    .await
                {
                    Ok((bytes, total)) => {
                        if total > MAX_PATCH_FILE_BYTES as u64 || bytes.len() as u64 != total {
                            return Err(format!(
                                "目标文件 {} 超过 2MB 补丁上限，拒绝覆盖/删除。",
                                path.display()
                            ));
                        }
                        return Ok((Some(bytes), true));
                    }
                    Err(_) if fs::symlink_metadata(path).is_err() => return Ok((None, false)),
                    Err(pe) => {
                        return Err(format!(
                            "无法备份现有文件 {}（本地：{local_err}；特权通道：{pe}），已中止以防回滚丢数据。",
                            path.display()
                        ))
                    }
                }
            }
            Err(local_err)
        }
    }
}

async fn write_text_with_priv(
    path: &Path,
    content: &str,
    priv_fs: Option<&dyn PrivilegedFileBackend>,
) -> Result<bool, String> {
    let local_err = path
        .parent()
        .map(fs::create_dir_all)
        .transpose()
        .and_then(|_| fs::write(path, content))
        .err();
    let Some(err) = local_err else {
        return Ok(false);
    };
    if let Some(backend) = priv_fs {
        backend
            .write_bytes(&path.to_string_lossy(), content.as_bytes())
            .await
            .map_err(|pe| {
                format!(
                    "写入文件 {} 失败（本地：{err}；特权通道：{pe}）",
                    path.display()
                )
            })?;
        return Ok(true);
    }
    Err(format!(
        "写入文件 {} 失败：{err}（请检查目标目录是否可写，或切换到可写工作目录）",
        path.display()
    ))
}

async fn delete_file_with_priv(
    path: &Path,
    priv_fs: Option<&dyn PrivilegedFileBackend>,
) -> Result<bool, String> {
    match fs::remove_file(path) {
        Ok(()) => Ok(false),
        Err(err) => {
            if let Some(backend) = priv_fs {
                backend
                    .delete_path(&path.to_string_lossy())
                    .await
                    .map_err(|pe| {
                        format!(
                            "删除文件 {} 失败（本地：{err}；特权通道：{pe}）",
                            path.display()
                        )
                    })?;
                return Ok(true);
            }
            Err(format!("删除文件 {} 失败：{err}", path.display()))
        }
    }
}

async fn rollback_backups_async(
    backups: &[PatchBackup],
    priv_fs: Option<&dyn PrivilegedFileBackend>,
) {
    for b in backups.iter().rev() {
        if b.via_priv {
            if let Some(backend) = priv_fs {
                match &b.prev {
                    Some(content) => {
                        let _ = backend
                            .write_bytes(&b.path.to_string_lossy(), content)
                            .await;
                    }
                    None => {
                        let _ = backend.delete_path(&b.path.to_string_lossy()).await;
                    }
                }
                continue;
            }
        }
        match &b.prev {
            Some(content) => {
                let _ = fs::write(&b.path, content);
            }
            None => {
                let _ = fs::remove_file(&b.path);
            }
        }
    }
}

fn plan_single_patch_sync(
    workspace_root: &Path,
    fp: FilePatch,
    virtual_fs: &mut HashMap<PathBuf, Option<String>>,
) -> Result<(String, PlannedWrite), String> {
    let is_delete = fp.new_path.is_none();
    let is_create = fp.old_path.is_none();
    let is_move = !is_delete && !is_create && fp.old_path.as_deref() != fp.new_path.as_deref();
    let src_rel = fp
        .old_path
        .as_deref()
        .or(fp.new_path.as_deref())
        .ok_or_else(|| "补丁缺少文件路径。".to_string())?;
    let dst_rel = fp.new_path.as_deref().unwrap_or(src_rel);
    let src_resolved = resolve_safe_path(workspace_root, src_rel)?;
    let dst_resolved = resolve_safe_path(workspace_root, dst_rel)?;

    if is_delete {
        if is_protected_delete_root(&src_resolved, workspace_root) {
            return Err(format!("拒绝删除受保护目录/根路径：{src_rel}"));
        }
        let original = match virtual_fs.get(&src_resolved) {
            Some(Some(cached)) => cached.clone(),
            Some(None) => return Err(format!("待删除文件 {src_rel} 已在前序补丁中被删除。")),
            None => {
                if !src_resolved.exists() {
                    return Err(format!("待删除文件不存在：{src_rel}"));
                }
                read_bounded_patch_text(&src_resolved, src_rel)?
            }
        };
        if !fp.hunks.is_empty() {
            let _ = apply_hunks(&original, &fp.hunks, src_rel)?;
        }
        virtual_fs.insert(src_resolved.clone(), None);
        Ok((format!("D {src_rel}"), PlannedWrite::Delete(src_resolved)))
    } else if is_create {
        let next = apply_hunks("", &fp.hunks, dst_rel)?;
        if next.len() > MAX_PATCH_FILE_BYTES {
            return Err(format!("补丁产物 {dst_rel} 超过单文件 2MB 上限。"));
        }
        virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
        Ok((
            format!("A {dst_rel}"),
            PlannedWrite::Write(dst_resolved, next),
        ))
    } else {
        let original = match virtual_fs.get(&src_resolved) {
            Some(Some(cached)) => cached.clone(),
            Some(None) => return Err(format!("源文件 {src_rel} 已在前序补丁中被删除。")),
            None => read_bounded_patch_text(&src_resolved, src_rel)?,
        };
        let next = apply_hunks(&original, &fp.hunks, src_rel)?;
        if next.len() > MAX_PATCH_FILE_BYTES {
            return Err(format!("补丁产物 {dst_rel} 超过单文件 2MB 上限。"));
        }
        if is_move {
            if is_protected_delete_root(&src_resolved, workspace_root) {
                return Err(format!("拒绝移走受保护目录/根路径：{src_rel}"));
            }
            virtual_fs.insert(src_resolved.clone(), None);
            virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
            Ok((
                format!("R {src_rel} -> {dst_rel}"),
                PlannedWrite::MoveWrite {
                    src: src_resolved,
                    dst: dst_resolved,
                    content: next,
                },
            ))
        } else {
            virtual_fs.insert(dst_resolved.clone(), Some(next.clone()));
            Ok((
                format!("M {dst_rel}"),
                PlannedWrite::Write(dst_resolved, next),
            ))
        }
    }
}

fn commit_plans_sync(plans: Vec<(String, PlannedWrite)>) -> Result<String, String> {
    let mut backups: Vec<(PathBuf, Option<Vec<u8>>)> = Vec::with_capacity(plans.len() * 2);
    let mut report = Vec::with_capacity(plans.len());
    for (label, action) in plans {
        match action {
            PlannedWrite::Write(path, content) => {
                let prev = match read_bounded_backup_bytes(&path) {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups(&backups);
                        return Err(e);
                    }
                };
                backups.push((path.clone(), prev));
                if let Some(parent) = path.parent() {
                    if let Err(e) = fs::create_dir_all(parent) {
                        rollback_backups(&backups);
                        return Err(format!("创建目录 {} 失败：{e}", parent.display()));
                    }
                }
                if let Err(e) = fs::write(&path, content) {
                    rollback_backups(&backups);
                    return Err(format!("写入文件 {} 失败：{e}", path.display()));
                }
            }
            PlannedWrite::MoveWrite { src, dst, content } => {
                let prev_dst = match read_bounded_backup_bytes(&dst) {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups(&backups);
                        return Err(e);
                    }
                };
                backups.push((dst.clone(), prev_dst));
                if let Some(parent) = dst.parent() {
                    if let Err(e) = fs::create_dir_all(parent) {
                        rollback_backups(&backups);
                        return Err(format!("创建目录 {} 失败：{e}", parent.display()));
                    }
                }
                if let Err(e) = fs::write(&dst, content) {
                    rollback_backups(&backups);
                    return Err(format!("写入文件 {} 失败：{e}", dst.display()));
                }
                let prev_src = match read_bounded_backup_bytes(&src) {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups(&backups);
                        return Err(e);
                    }
                };
                backups.push((src.clone(), prev_src));
                if let Err(e) = fs::remove_file(&src) {
                    rollback_backups(&backups);
                    return Err(format!("删除原文件 {} 失败：{e}", src.display()));
                }
            }
            PlannedWrite::Delete(path) => {
                let prev = match read_bounded_backup_bytes(&path) {
                    Ok(v) => v,
                    Err(e) => {
                        rollback_backups(&backups);
                        return Err(e);
                    }
                };
                backups.push((path.clone(), prev));
                if let Err(e) = fs::remove_file(&path) {
                    rollback_backups(&backups);
                    return Err(format!("删除文件 {} 失败：{e}", path.display()));
                }
            }
        }
        report.push(label);
    }
    Ok(format!(
        "已原子应用 {} 处文件补丁：\n{}",
        report.len(),
        report.join("\n")
    ))
}

fn rollback_backups(backups: &[(PathBuf, Option<Vec<u8>>)]) {
    for (path, prev) in backups.iter().rev() {
        match prev {
            Some(content) => {
                let _ = fs::write(path, content);
            }
            None => {
                let _ = fs::remove_file(path);
            }
        }
    }
}

/// 打包工作区目录为 ZIP 字节流（内置 20MB 总大小上限，自动跳过 `.git` / `target` / `node_modules`）。
pub fn export_workspace_zip(root: &Path) -> Result<Vec<u8>, String> {
    if !root.exists() {
        return Err(format!("工作区目录不存在：{}", root.display()));
    }
    let mut buf = Cursor::new(Vec::new());
    let mut zip = ZipWriter::new(&mut buf);
    let options = SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
    let mut total_bytes: u64 = 0;
    let mut file_count: usize = 0;

    let walker = WalkBuilder::new(root)
        .hidden(false)
        .git_ignore(true)
        .max_depth(Some(MAX_EXPORT_ZIP_DEPTH))
        .filter_entry(|entry| {
            if entry.depth() == 0 {
                return true;
            }
            let name = entry.file_name().to_string_lossy();
            !mio_model::is_ignored_repo_dir(&name)
        })
        .build();

    for entry_res in walker {
        let entry = entry_res.map_err(|e| format!("遍历工作区导出 ZIP 失败：{e}"))?;
        let path = entry.path();
        let Ok(meta) = fs::symlink_metadata(path) else {
            continue;
        };
        if meta.file_type().is_symlink() || !meta.is_file() {
            continue;
        }
        let Ok(rel) = path.strip_prefix(root) else {
            continue;
        };
        file_count += 1;
        if file_count > MAX_EXPORT_ZIP_FILES {
            return Err(format!(
                "工作区文件数超过 {MAX_EXPORT_ZIP_FILES} 个导出上限。"
            ));
        }
        let remaining = MAX_EXPORT_ZIP_BYTES.saturating_sub(total_bytes);
        if meta.len() > remaining {
            return Err(format!(
                "工作区文件总大小超过 {}MB 导出上限。",
                MAX_EXPORT_ZIP_BYTES / (1024 * 1024)
            ));
        }
        let rel_slash = rel.to_string_lossy().replace('\\', "/");
        zip.start_file(rel_slash, options)
            .map_err(|e| e.to_string())?;
        let file = fs::File::open(path).map_err(|e| e.to_string())?;
        let written = std::io::copy(&mut file.take(remaining + 1), &mut zip)
            .map_err(|e| e.to_string())?;
        total_bytes = total_bytes.saturating_add(written);
        if total_bytes > MAX_EXPORT_ZIP_BYTES {
            return Err(format!(
                "工作区文件总大小超过 {}MB 导出上限。",
                MAX_EXPORT_ZIP_BYTES / (1024 * 1024)
            ));
        }
    }

    zip.finish().map_err(|e| e.to_string())?;
    Ok(buf.into_inner())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    #[test]
    fn read_bounded_patch_text_rejects_oversized_file_before_loading() {
        let dir = std::env::temp_dir().join(format!(
            "mio_patch_bound_{}",
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        fs::create_dir_all(&dir).unwrap();
        let big = dir.join("big.txt");
        let f = fs::File::create(&big).unwrap();
        f.set_len((MAX_PATCH_FILE_BYTES + 1024) as u64).unwrap();

        let err = read_bounded_patch_text(&big, "big.txt").expect_err("must reject >2MB");
        assert!(err.contains("超过 2MB 补丁上限"), "got {err}");

        let small = dir.join("ok.txt");
        fs::write(&small, "hello\n").unwrap();
        assert_eq!(read_bounded_patch_text(&small, "ok.txt").unwrap(), "hello\n");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn apply_unified_patch_atomic_composes_chained_same_file_patches_and_preserves_binary_backup_on_rollback() {
        let dir = std::env::temp_dir().join(format!(
            "mio_patch_chain_{}",
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        fs::create_dir_all(&dir).unwrap();
        let target = dir.join("note.txt");
        fs::write(&target, "alpha\nbeta\ngamma\n").unwrap();

        // 1. 同一补丁包内连续修改同一文件：第二次修改必须基于第一次的虚拟态而非磁盘旧态
        let chained = "*** Begin Patch\n*** Update File: note.txt\n@@\n-alpha\n+ALPHA\n beta\n*** Update File: note.txt\n@@\n ALPHA\n-beta\n+BETA\n*** End Patch\n";
        apply_unified_patch_atomic(&dir, chained).expect("chained same-file patch must compose");
        assert_eq!(fs::read_to_string(&target).unwrap(), "ALPHA\nBETA\ngamma\n");

        // 2. 覆盖已有非 UTF-8 文件后若后续步骤失败，回滚必须原样恢复二进制字节而非误删原文件
        let bin_file = dir.join("raw.bin");
        let raw_bytes = vec![0x89, 0x50, 0x4E, 0x47, 0xFF, 0x00, 0xFE];
        fs::write(&bin_file, &raw_bytes).unwrap();
        let big_file = dir.join("too_big.bin");
        fs::File::create(&big_file)
            .unwrap()
            .set_len((MAX_PATCH_FILE_BYTES + 1024) as u64)
            .unwrap();
        let rollback_patch = "*** Begin Patch\n*** Add File: raw.bin\n+replaced\n*** Add File: too_big.bin\n+cannot overwrite\n*** End Patch\n";
        let err = apply_unified_patch_atomic(&dir, rollback_patch)
            .expect_err("oversized pre-existing target must fail and roll back");
        assert!(err.contains("超过 2MB"), "got {err}");
        assert_eq!(
            fs::read(&bin_file).unwrap(),
            raw_bytes,
            "pre-existing non-UTF8 file must be restored verbatim on rollback"
        );

        let _ = fs::remove_dir_all(&dir);
    }
}
