use crate::registry::{
    arg_bool, arg_raw_str, arg_str, opt_positive_usize, Tool, ToolCallContext, ToolResult,
};
use crate::workenv_priv::{
    active_privileged, is_protected_delete_root_for_ctx, move_path_local_with_exdev_fallback,
    priv_edit_file, priv_list_files, priv_read_file, priv_write_file, resolve_tool_path,
    resolve_tool_path_no_follow_leaf, strip_windows_verbatim_prefix,
};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::fs::{self, File, OpenOptions};
use std::io::{BufRead, BufReader, Read, Write};
use std::path::Path;

const LIST_MAX_ENTRIES: usize = 500;
const READ_MAX_BYTES: usize = 512 * 1024;
/// 单行读入缓冲硬上限（64 KiB，足以容纳 4000 个 4 字节 UTF-8 字符，防止无换行巨型文件触发 OOM）。
const READ_MAX_LINE_BYTES: usize = 64 * 1024;
pub(crate) const READ_DEFAULT_LIMIT_LINES: usize = 400;
pub(crate) const READ_MAX_LINE_CHARS: usize = 4_000;
const WRITE_MAX_BYTES: usize = 2 * 1024 * 1024;

/// 有界读行：仅在 `capture == true` 时最多捕获 `READ_MAX_LINE_BYTES` 字节，超出部分或非目标行零堆分配跳过至 `\n`/EOF。
fn read_line_bounded(
    reader: &mut impl BufRead,
    buf: &mut Vec<u8>,
    capture: bool,
) -> std::io::Result<(usize, bool)> {
    buf.clear();
    let mut total_bytes = 0usize;
    let mut truncated = false;
    loop {
        let chunk = reader.fill_buf()?;
        if chunk.is_empty() {
            break;
        }
        let newline_pos = chunk.iter().position(|&b| b == b'\n');
        let consume_len = newline_pos.map_or(chunk.len(), |pos| pos + 1);
        total_bytes = total_bytes.saturating_add(consume_len);
        if capture {
            let content_len = newline_pos.unwrap_or(chunk.len());
            if buf.len() < READ_MAX_LINE_BYTES {
                let take = (READ_MAX_LINE_BYTES - buf.len()).min(content_len);
                buf.extend_from_slice(&chunk[..take]);
                if take < content_len {
                    truncated = true;
                }
            } else if content_len > 0 {
                truncated = true;
            }
        }
        reader.consume(consume_len);
        if newline_pos.is_some() {
            break;
        }
    }
    Ok((total_bytes, truncated))
}

pub(crate) fn truncate_long_line(line: &str) -> std::borrow::Cow<'_, str> {
    if line.len() <= READ_MAX_LINE_CHARS || line.chars().count() <= READ_MAX_LINE_CHARS {
        return std::borrow::Cow::Borrowed(line);
    }
    let total = line.chars().count();
    let head: String = line.chars().take(READ_MAX_LINE_CHARS).collect();
    std::borrow::Cow::Owned(format!(
        "{head}...（本行共 {total} 字符，已截断至 {READ_MAX_LINE_CHARS} 字符）"
    ))
}

// ---- 1. workenv_list_files ----

pub struct WorkEnvListFilesTool;

#[async_trait]
impl Tool for WorkEnvListFilesTool {
    fn name(&self) -> &str {
        "workenv_list_files"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: format!(
                "列出工作区目录内容：返回 path 下的文件与子目录（目录以 / 后缀），path 省略表示当前工作区根目录，单次最多 {LIST_MAX_ENTRIES} 条。"
            ),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "相对工作区或已授权目录的路径，省略 = 工作区根目录" }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let rel = arg_str(args, "path").unwrap_or("").to_string();
        let target = match resolve_tool_path(ctx, &rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let root = ctx.workspace_root.clone();
        let target_bg = target.clone();
        let rel_bg = rel.clone();
        let local = tokio::task::spawn_blocking(move || {
            let rd = fs::read_dir(&target_bg)?;
            let clean_root = strip_windows_verbatim_prefix(
                fs::canonicalize(&root).unwrap_or_else(|_| root.clone()),
            );
            let mut entries = Vec::new();
            let mut io_errors: usize = 0;
            let mut first_err: Option<std::io::Error> = None;
            for item_res in rd {
                let item = match item_res {
                    Ok(e) => e,
                    Err(e) => {
                        io_errors += 1;
                        if first_err.is_none() {
                            first_err = Some(e);
                        }
                        continue;
                    }
                };
                let meta = item.metadata().ok();
                let is_dir = meta.as_ref().map(|m| m.is_dir()).unwrap_or(false);
                let size = meta.as_ref().map(|m| m.len()).unwrap_or(0);
                let item_path = strip_windows_verbatim_prefix(item.path());
                let rel_path = item_path
                    .strip_prefix(&root)
                    .or_else(|_| item_path.strip_prefix(&clean_root))
                    .unwrap_or(&item_path)
                    .to_string_lossy()
                    .replace('\\', "/");
                entries.push((rel_path, is_dir, size));
            }
            if entries.is_empty() && io_errors > 0 {
                if let Some(err) = first_err {
                    return Err(err);
                }
            }
            entries.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
            let truncated = entries.len() > LIST_MAX_ENTRIES;
            entries.truncate(LIST_MAX_ENTRIES);
            if entries.is_empty() {
                return Ok(ToolResult::ok(format!("（目录为空：{}）", if rel_bg.is_empty() { "/" } else { &rel_bg })));
            }
            let mut lines = Vec::with_capacity(entries.len() + 2);
            lines.push(format!(
                "目录 {} 共 {} 条{}",
                if rel_bg.is_empty() { "/" } else { &rel_bg },
                entries.len(),
                if truncated { "（已截断）" } else { "" }
            ));
            for (p, is_dir, size) in entries {
                if is_dir {
                    lines.push(format!("{p}/"));
                } else {
                    lines.push(format!("{p} ({})", fmt_bytes(size)));
                }
            }
            if io_errors > 0 {
                lines.push(format!("（警告：枚举目录时遇到 {io_errors} 个条目读取错误已跳过）"));
            }
            Ok::<ToolResult, std::io::Error>(ToolResult::ok(lines.join("\n")))
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_list_files(priv_fs.as_ref(), &target, &rel, LIST_MAX_ENTRIES).await;
                }
                ToolResult::err(format!("无法读取目录：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

// ---- 2. workenv_read_file ----

pub struct WorkEnvReadFileTool;

#[async_trait]
impl Tool for WorkEnvReadFileTool {
    fn name(&self) -> &str {
        "workenv_read_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取工作区文本文件（支持按行 offset/limit 分段读取并带行号；默认每页 400 行、单行截断 4000 字符、单次上限 512KB）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "相对工作区或已授权目录的文件路径" },
                    "offset": { "type": "integer", "description": "起始行号（从 1 开始）" },
                    "limit": { "type": "integer", "description": "最多读取行数" }
                },
                "required": ["path"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(rel) = arg_str(args, "path") else {
            return ToolResult::err("缺少路径参数 path。");
        };
        let target = match resolve_tool_path(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let offset = opt_positive_usize(args, "offset");
        let limit = opt_positive_usize(args, "limit");
        let target_bg = target.clone();

        let local = tokio::task::spawn_blocking(move || -> Result<ToolResult, std::io::Error> {
            if offset.is_some() || limit.is_some() {
                let file = File::open(&target_bg)?;
                let mut reader = BufReader::new(file);
                let start_line = offset.unwrap_or(1).max(1);
                let max_lines = limit.unwrap_or(READ_DEFAULT_LIMIT_LINES).max(1);
                let mut line_no = 0usize;
                let mut collected = 0usize;
                let mut out = String::new();
                let mut raw_buf = Vec::new();
                let mut byte_capped = false;
                loop {
                    let want_capture = line_no + 1 >= start_line && collected < max_lines && !byte_capped;
                    let (read_n, line_byte_truncated) =
                        read_line_bounded(&mut reader, &mut raw_buf, want_capture)?;
                    if read_n == 0 {
                        break;
                    }
                    line_no += 1;
                    if !want_capture {
                        continue;
                    }
                    while matches!(raw_buf.last(), Some(b'\n' | b'\r')) {
                        raw_buf.pop();
                    }
                    let line_str = String::from_utf8_lossy(&raw_buf);
                    let safe_line = truncate_long_line(&line_str);
                    let formatted = if line_byte_truncated
                        && !safe_line.contains("已截断至")
                    {
                        format!("{line_no}: {safe_line}...（本行超 {READ_MAX_LINE_BYTES} 字节已截断）\n")
                    } else {
                        format!("{line_no}: {safe_line}\n")
                    };
                    if out.len() + formatted.len() > READ_MAX_BYTES {
                        byte_capped = true;
                    } else {
                        out.push_str(&formatted);
                        collected += 1;
                    }
                }
                let shown_start = start_line;
                let shown_end = start_line.saturating_add(collected).saturating_sub(1);
                if byte_capped {
                    out.push_str(&format!(
                        "（显示第 {shown_start}-{shown_end} 行，单次输出已达 512KB 上限，共 {line_no} 行）"
                    ));
                } else {
                    out.push_str(&format!(
                        "（显示第 {shown_start}-{shown_end} 行，共 {line_no} 行）"
                    ));
                }
                return Ok(ToolResult::ok(out));
            }

            let file = File::open(&target_bg)?;
            let total_bytes = file.metadata().map(|m| m.len() as usize).unwrap_or(0);
            let mut buf = Vec::with_capacity(total_bytes.min(READ_MAX_BYTES + 1));
            file.take((READ_MAX_BYTES + 1) as u64).read_to_end(&mut buf)?;
            let truncated = buf.len() > READ_MAX_BYTES;
            if truncated {
                buf.truncate(READ_MAX_BYTES);
            }
            let raw_text = String::from_utf8_lossy(&buf);
            let text = if raw_text.lines().any(|l| l.len() > READ_MAX_LINE_CHARS) {
                raw_text
                    .split('\n')
                    .map(|l| truncate_long_line(l.trim_end_matches('\r')).into_owned())
                    .collect::<Vec<_>>()
                    .join("\n")
            } else {
                raw_text.into_owned()
            };
            if truncated {
                let remain = total_bytes.saturating_sub(READ_MAX_BYTES);
                Ok(ToolResult::ok(format!(
                    "{text}\n\n（文件过大，已截断至 512KB，剩余约 {remain} 字节；请用 offset/limit 分段读取）"
                )))
            } else {
                Ok(ToolResult::ok(text))
            }
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_read_file(priv_fs.as_ref(), &target, offset, limit, READ_MAX_BYTES)
                        .await;
                }
                ToolResult::err(format!("读取文件失败：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

// ---- 3. workenv_write_file ----

pub struct WorkEnvWriteFileTool;

#[async_trait]
impl Tool for WorkEnvWriteFileTool {
    fn name(&self) -> &str {
        "workenv_write_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "新建、整文件覆盖或末尾追加（append=true）写入工作区文本文件（自动建父目录，上限 2MB）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "相对工作区或已授权目录的文件路径" },
                    "content": { "type": "string", "description": "写入内容" },
                    "append": { "type": "boolean", "description": "true = 追加到末尾，缺省 false = 整文件覆盖" }
                },
                "required": ["path", "content"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let p = arg_str(args, "path").unwrap_or("?");
        let append = arg_bool(args, "append");
        if append {
            format!("追加写入文件：{p}")
        } else {
            format!("写入文件：{p}")
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(rel) = arg_str(args, "path") else {
            return ToolResult::err("缺少路径参数 path。");
        };
        let Some(content) = arg_raw_str(args, "content") else {
            return ToolResult::err("缺少内容参数 content。");
        };
        if content.len() > WRITE_MAX_BYTES {
            return ToolResult::err("写入内容超过 2MB 上限。");
        }
        let target = match resolve_tool_path(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let append = arg_bool(args, "append");
        let content_owned = content.to_string();
        let rel_owned = rel.to_string();
        let target_bg = target.clone();

        let local = tokio::task::spawn_blocking(move || -> Result<ToolResult, std::io::Error> {
            if let Some(parent) = target_bg.parent() {
                fs::create_dir_all(parent)?;
            }
            if append {
                OpenOptions::new()
                    .create(true)
                    .append(true)
                    .open(&target_bg)?
                    .write_all(content_owned.as_bytes())?;
            } else {
                fs::write(&target_bg, content_owned.as_bytes())?;
            }
            Ok(ToolResult::ok(format!(
                "已{} {rel_owned}（{}）",
                if append { "追加写入" } else { "写入" },
                fmt_bytes(content_owned.len() as u64)
            )))
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_write_file(
                        priv_fs.as_ref(),
                        &target,
                        rel,
                        content,
                        append,
                        WRITE_MAX_BYTES,
                    )
                    .await;
                }
                ToolResult::err(format!("写入失败：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

// ---- 4. workenv_edit_file ----

pub struct WorkEnvEditFileTool;

#[async_trait]
impl Tool for WorkEnvEditFileTool {
    fn name(&self) -> &str {
        "workenv_edit_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "局部精确替换文件内容（old_string -> new_string；命中多处时除非 replace_all=true 否则拒绝）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "相对工作区或已授权目录的文件路径" },
                    "old_string": { "type": "string", "description": "要替换的精确原文片段" },
                    "new_string": { "type": "string", "description": "替换后的新内容" },
                    "replace_all": { "type": "boolean", "description": "是否替换全部匹配项（默认 false）" }
                },
                "required": ["path", "old_string", "new_string"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        format!("编辑文件：{}", arg_str(args, "path").unwrap_or("?"))
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(rel) = arg_str(args, "path") else {
            return ToolResult::err("缺少路径参数 path。");
        };
        let Some(old_s) = arg_raw_str(args, "old_string") else {
            return ToolResult::err("缺少参数 old_string。");
        };
        let Some(new_s) = arg_raw_str(args, "new_string") else {
            return ToolResult::err("缺少参数 new_string。");
        };
        if old_s.is_empty() {
            return ToolResult::err("old_string 不能为空。");
        }
        let target = match resolve_tool_path(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let replace_all = arg_bool(args, "replace_all");
        let old_owned = old_s.to_string();
        let new_owned = new_s.to_string();
        let rel_owned = rel.to_string();
        let target_bg = target.clone();

        let local = tokio::task::spawn_blocking(move || -> Result<ToolResult, std::io::Error> {
            use std::io::Read;
            let file = fs::File::open(&target_bg)?;
            let mut raw = Vec::new();
            file.take((WRITE_MAX_BYTES as u64).saturating_add(1))
                .read_to_end(&mut raw)?;
            if raw.len() > WRITE_MAX_BYTES {
                return Ok(ToolResult::err("原文件超过 2MB 编辑上限，请改用命令行分段处理。"));
            }
            let content = String::from_utf8(raw).map_err(|e| {
                std::io::Error::new(std::io::ErrorKind::InvalidData, format!("非 UTF-8 文件：{e}"))
            })?;
            let matches = content.matches(&old_owned).count();
            if matches == 0 {
                return Ok(ToolResult::err(format!(
                    "在 {rel_owned} 中未找到匹配的 old_string。"
                )));
            }
            if matches > 1 && !replace_all {
                return Ok(ToolResult::err(format!(
                    "在 {rel_owned} 中找到 {matches} 处匹配，请提供更长上下文或传 replace_all=true。"
                )));
            }
            let updated = if replace_all {
                content.replace(&old_owned, &new_owned)
            } else {
                content.replacen(&old_owned, &new_owned, 1)
            };
            if updated.len() > WRITE_MAX_BYTES {
                return Ok(ToolResult::err("编辑后文件超过 2MB 上限。"));
            }
            fs::write(&target_bg, updated.as_bytes())?;
            Ok(ToolResult::ok(format!(
                "已更新 {rel_owned}（替换 {} 处）",
                if replace_all { matches } else { 1 }
            )))
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_edit_file(
                        priv_fs.as_ref(),
                        &target,
                        rel,
                        old_s,
                        new_s,
                        replace_all,
                        WRITE_MAX_BYTES,
                    )
                    .await;
                }
                ToolResult::err(format!("编辑文件失败：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

// ---- 5. workenv_delete_file & 6. workenv_move_file ----

pub struct WorkEnvDeleteFileTool;

#[async_trait]
impl Tool for WorkEnvDeleteFileTool {
    fn name(&self) -> &str {
        "workenv_delete_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除工作区中的文件或目录（目录递归删除，禁止删根）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "相对工作区或已授权目录的文件/目录路径" }
                },
                "required": ["path"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        format!("删除：{}", arg_str(args, "path").unwrap_or("?"))
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(rel) = arg_str(args, "path") else {
            return ToolResult::err("缺少路径参数 path。");
        };
        let target = match resolve_tool_path_no_follow_leaf(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        if is_protected_delete_root_for_ctx(&target, ctx) {
            return ToolResult::err("禁止删除工作区根目录、已授权存储根目录或系统关键根目录。");
        }
        let rel_owned = rel.to_string();
        let target_bg = target.clone();
        let local = tokio::task::spawn_blocking(move || -> Result<ToolResult, std::io::Error> {
            let meta = fs::symlink_metadata(&target_bg)?;
            let ft = meta.file_type();
            let is_link = ft.is_symlink() || {
                #[cfg(windows)]
                {
                    use std::os::windows::fs::MetadataExt;
                    meta.file_attributes() & 0x0400 != 0
                }
                #[cfg(not(windows))]
                {
                    false
                }
            };
            if is_link {
                #[cfg(windows)]
                {
                    if let Err(file_err) = fs::remove_file(&target_bg) {
                        fs::remove_dir(&target_bg).map_err(|_| file_err)?;
                    }
                }
                #[cfg(not(windows))]
                {
                    fs::remove_file(&target_bg)?;
                }
            } else if ft.is_dir() {
                fs::remove_dir_all(&target_bg)?;
            } else {
                fs::remove_file(&target_bg)?;
            }
            Ok(ToolResult::ok(format!("已删除 {rel_owned}")))
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return match priv_fs.delete_path(&target.to_string_lossy()).await {
                        Ok(()) => ToolResult::ok(format!("已删除 {rel}（特权通道）")),
                        Err(pe) => ToolResult::err(format!("特权删除失败：{pe}")),
                    };
                }
                ToolResult::err(format!("删除失败：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

pub struct WorkEnvMoveFileTool;

#[async_trait]
impl Tool for WorkEnvMoveFileTool {
    fn name(&self) -> &str {
        "workenv_move_file"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在工作区内移动或重命名文件/目录（目标已存在时拒绝，防误覆盖）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "source": { "type": "string", "description": "源路径" },
                    "destination": { "type": "string", "description": "目标路径（不得已存在）" }
                },
                "required": ["source", "destination"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        format!(
            "移动：{} -> {}",
            arg_str(args, "source").unwrap_or("?"),
            arg_str(args, "destination").unwrap_or("?")
        )
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(src_rel) = arg_str(args, "source") else {
            return ToolResult::err("缺少源路径 source。");
        };
        let Some(dst_rel) = arg_str(args, "destination") else {
            return ToolResult::err("缺少目标路径 destination。");
        };
        let src = match resolve_tool_path_no_follow_leaf(ctx, src_rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        if is_protected_delete_root_for_ctx(&src, ctx) {
            return ToolResult::err("禁止移动工作区根目录、已授权存储根目录或系统关键根目录。");
        }
        let dst = match resolve_tool_path_no_follow_leaf(ctx, dst_rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        if is_protected_delete_root_for_ctx(&dst, ctx) {
            return ToolResult::err("禁止移动至工作区根目录、已授权存储根目录或系统关键根目录。");
        }
        let msg_ok = format!("已移动 {src_rel} -> {dst_rel}");
        let src_bg = src.clone();
        let dst_bg = dst.clone();
        let local = tokio::task::spawn_blocking(move || -> Result<ToolResult, std::io::Error> {
            if fs::symlink_metadata(&src_bg).is_err() {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::NotFound,
                    "源路径不存在。",
                ));
            }
            if fs::symlink_metadata(&dst_bg).is_ok() {
                return Ok(ToolResult::err("目标路径已存在，已拒绝覆盖。"));
            }
            if let Some(parent) = dst_bg.parent() {
                let _ = fs::create_dir_all(parent);
            }
            move_path_local_with_exdev_fallback(&src_bg, &dst_bg)?;
            Ok(ToolResult::ok(msg_ok))
        })
        .await;
        match local {
            Ok(Ok(res)) => res,
            Ok(Err(e)) => {
                if let Some(priv_fs) = active_privileged(ctx) {
                    return match priv_fs
                        .move_path(&src.to_string_lossy(), &dst.to_string_lossy())
                        .await
                    {
                        Ok(()) => ToolResult::ok(format!("已移动 {src_rel} -> {dst_rel}（特权通道）")),
                        Err(pe) => ToolResult::err(format!("特权移动失败：{pe}")),
                    };
                }
                ToolResult::err(format!("移动失败：{e}"))
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

pub fn fmt_bytes(bytes: u64) -> String {
    if bytes < 1024 {
        format!("{bytes} B")
    } else if bytes < 1024 * 1024 {
        format!("{:.1} KB", bytes as f64 / 1024.0)
    } else {
        format!("{:.1} MB", bytes as f64 / (1024.0 * 1024.0))
    }
}

pub fn is_likely_binary(path: &Path) -> bool {
    let Ok(mut f) = fs::File::open(path) else {
        return false;
    };
    let mut buf = [0u8; 512];
    let n = std::io::Read::read(&mut f, &mut buf).unwrap_or(0);
    buf[..n].contains(&0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn read_line_bounded_caps_giant_single_line_and_skips_non_target_lines_without_alloc() {
        let mut payload = vec![b'x'; READ_MAX_LINE_BYTES * 3];
        payload.push(b'\n');
        payload.extend_from_slice(b"second-line\n");

        let mut reader = BufReader::new(Cursor::new(payload));
        let mut buf = Vec::new();
        let (n1, trunc1) = read_line_bounded(&mut reader, &mut buf, true).unwrap();
        assert_eq!(n1, READ_MAX_LINE_BYTES * 3 + 1);
        assert!(trunc1, "giant line must be marked truncated");
        assert_eq!(buf.len(), READ_MAX_LINE_BYTES, "captured buffer must stay capped at 64 KiB");

        let (n2, trunc2) = read_line_bounded(&mut reader, &mut buf, true).unwrap();
        assert_eq!(n2, "second-line\n".len());
        assert!(!trunc2);
        assert_eq!(buf, b"second-line");

        // Non-capture skip must keep buffer empty
        let mut reader2 = BufReader::new(Cursor::new(vec![b'y'; READ_MAX_LINE_BYTES * 2]));
        let (n_skip, trunc_skip) = read_line_bounded(&mut reader2, &mut buf, false).unwrap();
        assert_eq!(n_skip, READ_MAX_LINE_BYTES * 2);
        assert!(!trunc_skip);
        assert!(buf.is_empty());
    }

    #[tokio::test]
    async fn delete_file_tool_unlinks_directory_link_without_deleting_target_contents() {
        let base = std::env::temp_dir().join(format!("mio-del-link-{}", uuid::Uuid::new_v4()));
        let target_dir = base.join("real_dir");
        std::fs::create_dir_all(&target_dir).unwrap();
        let victim = target_dir.join("keep.txt");
        std::fs::write(&victim, "precious").unwrap();

        let link = base.join("alias_dir");
        #[cfg(unix)]
        let linked = std::os::unix::fs::symlink(&target_dir, &link).is_ok();
        #[cfg(windows)]
        let linked = std::os::windows::fs::symlink_dir(&target_dir, &link).is_ok()
            || std::process::Command::new("cmd")
                .args([
                    "/C",
                    "mklink",
                    "/J",
                    &link.to_string_lossy(),
                    &target_dir.to_string_lossy(),
                ])
                .output()
                .map(|o| o.status.success())
                .unwrap_or(false);
        assert!(linked, "failed to create test directory link");

        let ctx = ToolCallContext {
            workspace_root: base.clone(),
            ..ToolCallContext::default()
        };
        let mut args = Map::new();
        args.insert("path".into(), json!("alias_dir"));
        let res = WorkEnvDeleteFileTool.invoke(&args, &ctx).await;
        assert!(!res.is_error, "expected link deletion ok, got: {}", res.text);
        assert!(
            std::fs::symlink_metadata(&link).is_err(),
            "link itself must be removed"
        );
        assert_eq!(
            std::fs::read_to_string(&victim).unwrap(),
            "precious",
            "target directory contents must remain untouched"
        );
        let _ = std::fs::remove_dir_all(&base);
    }
}
