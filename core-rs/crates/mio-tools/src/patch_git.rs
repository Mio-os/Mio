//! 工作区高级工具：`workenv_apply_patch`（多文件 Unified Diff 原子应用与零脏写回滚）、
//! `workenv_git`（工作区 Git 常用读写命令）与工作区 ZIP 打包导出（20MB 护栏）。

use crate::registry::{resolve_safe_path, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use ignore::WalkBuilder;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};
use std::fs;
use std::io::{Cursor, Write};
use std::path::{Path, PathBuf};
use tokio::process::Command;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

const MAX_EXPORT_ZIP_BYTES: u64 = 20 * 1024 * 1024;
const MAX_GIT_OUTPUT_CHARS: usize = 24_000;

#[derive(Debug, Clone)]
struct FilePatch {
    old_path: Option<String>,
    new_path: Option<String>,
    hunks: Vec<Hunk>,
}

#[derive(Debug, Clone)]
struct Hunk {
    old_start: usize,
    lines: Vec<DiffLine>,
}

#[derive(Debug, Clone)]
enum DiffLine {
    Context(String),
    Remove(String),
    Add(String),
}

enum PlannedWrite {
    Write(PathBuf, String),
    Delete(PathBuf),
}

/// 多文件 Unified Diff 原子补丁工具：全部 hunk 先在内存中严格校验并演算，任一文件冲突即全盘拒绝、零半成品落盘。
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
            description: "将标准 Unified Diff（支持多文件新增/修改/删除）原子应用到工作区；任一 hunk 上下文不匹配时整批回滚拒绝。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "patch": {
                        "type": "string",
                        "description": "标准 unified diff 文本（含 --- a/...、+++ b/... 与 @@ -x,y +a,b @@ 块）"
                    }
                },
                "required": ["patch"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = args.get("patch").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 patch。");
        };
        match apply_unified_patch_atomic(&ctx.workspace_root, raw) {
            Ok(summary) => ToolResult::ok(summary),
            Err(e) => ToolResult::err(format!("应用补丁失败（已保持工作区原状）：{e}")),
        }
    }
}

pub fn apply_unified_patch_atomic(workspace_root: &Path, raw: &str) -> Result<String, String> {
    let file_patches = parse_unified_diff(raw)?;
    if file_patches.is_empty() {
        return Err("未解析到任何有效的文件补丁块（需要 --- / +++ 与 @@ hunk）。".into());
    }

    // 阶段 1：全量内存校验与演算，绝不提前改写磁盘
    let mut plans: Vec<(String, PlannedWrite)> = Vec::with_capacity(file_patches.len());
    for fp in file_patches {
        let is_delete = fp.new_path.is_none();
        let is_create = fp.old_path.is_none();
        let target_rel = fp
            .new_path
            .as_deref()
            .or(fp.old_path.as_deref())
            .ok_or_else(|| "补丁缺少文件路径。".to_string())?;
        let resolved = resolve_safe_path(workspace_root, target_rel)?;

        if is_delete {
            if !resolved.exists() {
                return Err(format!("待删除文件不存在：{target_rel}"));
            }
            let original = fs::read_to_string(&resolved)
                .map_err(|e| format!("读取 {target_rel} 失败：{e}"))?;
            let _ = apply_hunks(&original, &fp.hunks, target_rel)?;
            plans.push((format!("D {target_rel}"), PlannedWrite::Delete(resolved)));
        } else if is_create {
            let next = apply_hunks("", &fp.hunks, target_rel)?;
            plans.push((format!("A {target_rel}"), PlannedWrite::Write(resolved, next)));
        } else {
            let original = fs::read_to_string(&resolved)
                .map_err(|e| format!("读取 {target_rel} 失败：{e}"))?;
            let next = apply_hunks(&original, &fp.hunks, target_rel)?;
            plans.push((format!("M {target_rel}"), PlannedWrite::Write(resolved, next)));
        }
    }

    // 阶段 2：备份原始内容并落盘，若磁盘写入报错立即恢复
    let mut backups: Vec<(PathBuf, Option<String>)> = Vec::with_capacity(plans.len());
    let mut report = Vec::with_capacity(plans.len());
    for (label, action) in plans {
        match action {
            PlannedWrite::Write(path, content) => {
                let prev = fs::read_to_string(&path).ok();
                backups.push((path.clone(), prev));
                if let Some(parent) = path.parent() {
                    if let Err(e) = fs::create_dir_all(parent) {
                        rollback_backups(&backups);
                        return Err(format!("创建目录失败：{e}"));
                    }
                }
                if let Err(e) = fs::write(&path, content) {
                    rollback_backups(&backups);
                    return Err(format!("写入文件失败：{e}"));
                }
            }
            PlannedWrite::Delete(path) => {
                let prev = fs::read_to_string(&path).ok();
                backups.push((path.clone(), prev));
                if let Err(e) = fs::remove_file(&path) {
                    rollback_backups(&backups);
                    return Err(format!("删除文件失败：{e}"));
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

fn rollback_backups(backups: &[(PathBuf, Option<String>)]) {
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

fn clean_diff_path(raw: &str) -> Option<String> {
    let token = raw.split('\t').next().unwrap_or(raw).trim();
    if token.is_empty() || token == "/dev/null" {
        return None;
    }
    let stripped = token
        .strip_prefix("a/")
        .or_else(|| token.strip_prefix("b/"))
        .unwrap_or(token);
    Some(stripped.to_string())
}

fn parse_unified_diff(raw: &str) -> Result<Vec<FilePatch>, String> {
    let lines: Vec<&str> = raw.lines().collect();
    let mut i = 0;
    let mut patches = Vec::new();

    while i < lines.len() {
        let line = lines[i];
        if let Some(old_raw) = line.strip_prefix("--- ") {
            if i + 1 >= lines.len() {
                break;
            }
            let Some(new_raw) = lines[i + 1].strip_prefix("+++ ") else {
                i += 1;
                continue;
            };
            let old_path = clean_diff_path(old_raw);
            let new_path = clean_diff_path(new_raw);
            i += 2;
            let mut hunks = Vec::new();
            while i < lines.len() {
                let cur = lines[i];
                if cur.starts_with("--- ") || cur.starts_with("diff --git ") {
                    break;
                }
                if cur.starts_with("@@ ") {
                    let old_start = parse_hunk_old_start(cur)?;
                    i += 1;
                    let mut hunk_lines = Vec::new();
                    while i < lines.len() {
                        let hl = lines[i];
                        if hl.starts_with("@@ ")
                            || hl.starts_with("--- ")
                            || hl.starts_with("diff --git ")
                        {
                            break;
                        }
                        if let Some(rest) = hl.strip_prefix('+') {
                            hunk_lines.push(DiffLine::Add(rest.to_string()));
                        } else if let Some(rest) = hl.strip_prefix('-') {
                            hunk_lines.push(DiffLine::Remove(rest.to_string()));
                        } else if let Some(rest) = hl.strip_prefix(' ') {
                            hunk_lines.push(DiffLine::Context(rest.to_string()));
                        } else if hl == "\\ No newline at end of file" {
                            // ignore marker
                        } else {
                            hunk_lines.push(DiffLine::Context(hl.to_string()));
                        }
                        i += 1;
                    }
                    hunks.push(Hunk {
                        old_start,
                        lines: hunk_lines,
                    });
                } else {
                    i += 1;
                }
            }
            if !hunks.is_empty() {
                patches.push(FilePatch {
                    old_path,
                    new_path,
                    hunks,
                });
            }
        } else {
            i += 1;
        }
    }
    Ok(patches)
}

fn parse_hunk_old_start(header: &str) -> Result<usize, String> {
    // @@ -12,4 +12,5 @@
    let after = header
        .strip_prefix("@@ -")
        .ok_or_else(|| format!("非法 hunk 头：{header}"))?;
    let num_part = after.split([',', ' ']).next().unwrap_or("");
    num_part
        .parse::<usize>()
        .map_err(|_| format!("无法解析 hunk 起始行号：{header}"))
}

fn apply_hunks(original: &str, hunks: &[Hunk], file_label: &str) -> Result<String, String> {
    let had_trailing_nl = original.ends_with('\n');
    let mut src: Vec<String> = if original.is_empty() {
        Vec::new()
    } else {
        original.lines().map(ToOwned::to_owned).collect()
    };

    let mut offset: isize = 0;
    for hunk in hunks {
        let expected: Vec<&str> = hunk
            .lines
            .iter()
            .filter_map(|dl| match dl {
                DiffLine::Context(s) | DiffLine::Remove(s) => Some(s.as_str()),
                DiffLine::Add(_) => None,
            })
            .collect();

        let base_idx = if hunk.old_start == 0 {
            0
        } else {
            ((hunk.old_start as isize - 1) + offset).max(0) as usize
        };

        let match_pos = if expected.is_empty() {
            base_idx.min(src.len())
        } else if matches_at(&src, base_idx, &expected) {
            base_idx
        } else {
            // 允许在 ±20 行范围内轻微漂移自动对齐
            find_nearby_match(&src, base_idx, &expected, 20).ok_or_else(|| {
                format!(
                    "文件 {file_label} 在第 {} 行附近上下文不匹配，已拒绝整批补丁。",
                    hunk.old_start
                )
            })?
        };

        let replacement: Vec<String> = hunk
            .lines
            .iter()
            .filter_map(|dl| match dl {
                DiffLine::Context(s) | DiffLine::Add(s) => Some(s.clone()),
                DiffLine::Remove(_) => None,
            })
            .collect();

        let removed_len = expected.len();
        let added_len = replacement.len();
        src.splice(match_pos..match_pos + removed_len, replacement);
        offset += added_len as isize - removed_len as isize;
    }

    let mut out = src.join("\n");
    if !out.is_empty() && (had_trailing_nl || original.is_empty()) {
        out.push('\n');
    }
    Ok(out)
}

fn matches_at(src: &[String], start: usize, expected: &[&str]) -> bool {
    if start + expected.len() > src.len() {
        return false;
    }
    src[start..start + expected.len()]
        .iter()
        .zip(expected.iter())
        .all(|(a, b)| a == b)
}

fn find_nearby_match(
    src: &[String],
    hint: usize,
    expected: &[&str],
    radius: usize,
) -> Option<usize> {
    let low = hint.saturating_sub(radius);
    let high = (hint + radius).min(src.len().saturating_sub(expected.len()));
    for delta in 1..=radius {
        if let Some(p) = hint.checked_sub(delta) {
            if p >= low && matches_at(src, p, expected) {
                return Some(p);
            }
        }
        let p2 = hint + delta;
        if p2 <= high && matches_at(src, p2, expected) {
            return Some(p2);
        }
    }
    None
}

/// 工作区 Git 轻量工具（`status` / `diff` / `log` / `branch` / `checkout`）。
pub struct WorkEnvGitTool;

#[async_trait]
impl Tool for WorkEnvGitTool {
    fn name(&self) -> &str {
        "workenv_git"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在当前工作区执行常用 Git 操作（status / diff / log / branch / checkout）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": ["status", "diff", "log", "branch", "checkout"],
                        "description": "Git 子命令"
                    },
                    "target": {
                        "type": "string",
                        "description": "可选目标：diff 路径/分支名，checkout 分支或提交哈希"
                    },
                    "limit": {
                        "type": "integer",
                        "description": "log 条数上限（默认 15，最大 50）"
                    },
                    "staged": {
                        "type": "boolean",
                        "description": "diff 是否仅查看暂存区（--cached）"
                    }
                },
                "required": ["action"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = args.get("action").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 action。");
        };
        let target = args
            .get("target")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let mut git_args: Vec<String> = Vec::new();
        match action {
            "status" => {
                git_args.extend(["status".into(), "--short".into(), "--branch".into()]);
            }
            "diff" => {
                git_args.push("diff".into());
                if args.get("staged").and_then(Value::as_bool).unwrap_or(false) {
                    git_args.push("--cached".into());
                }
                if let Some(t) = target {
                    git_args.push("--".into());
                    git_args.push(t.to_string());
                }
            }
            "log" => {
                let limit = args
                    .get("limit")
                    .and_then(Value::as_u64)
                    .unwrap_or(15)
                    .clamp(1, 50);
                git_args.extend([
                    "log".into(),
                    format!("-n{limit}"),
                    "--oneline".into(),
                    "--decorate".into(),
                ]);
            }
            "branch" => {
                git_args.extend(["branch".into(), "-vv".into()]);
            }
            "checkout" => {
                let Some(t) = target else {
                    return ToolResult::err("checkout 需要提供 target 分支或提交名。");
                };
                if t.starts_with('-') {
                    return ToolResult::err("非法分支或目标名称。");
                }
                git_args.extend(["checkout".into(), t.to_string()]);
            }
            other => return ToolResult::err(format!("不支持的 Git 操作：{other}")),
        }

        let output = Command::new("git")
            .args(&git_args)
            .current_dir(&ctx.workspace_root)
            .output()
            .await;

        match output {
            Ok(out) => {
                let stdout = String::from_utf8_lossy(&out.stdout);
                let stderr = String::from_utf8_lossy(&out.stderr);
                let combined = if stderr.trim().is_empty() {
                    stdout.to_string()
                } else if stdout.trim().is_empty() {
                    stderr.to_string()
                } else {
                    format!("{stdout}\n{stderr}")
                };
                let trimmed: String = combined.chars().take(MAX_GIT_OUTPUT_CHARS).collect();
                if out.status.success() {
                    if trimmed.trim().is_empty() {
                        ToolResult::ok("（无输出）")
                    } else {
                        ToolResult::ok(trimmed)
                    }
                } else {
                    ToolResult::err(format!("git {action} 失败：\n{trimmed}"))
                }
            }
            Err(e) => ToolResult::err(format!("无法启动 git 进程：{e}")),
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

    let walker = WalkBuilder::new(root)
        .hidden(false)
        .git_ignore(true)
        .filter_entry(|entry| {
            let name = entry.file_name().to_string_lossy();
            name != ".git" && name != "node_modules" && name != "target"
        })
        .build();

    for entry in walker.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Ok(rel) = path.strip_prefix(root) else {
            continue;
        };
        let meta = fs::metadata(path).map_err(|e| e.to_string())?;
        total_bytes = total_bytes.saturating_add(meta.len());
        if total_bytes > MAX_EXPORT_ZIP_BYTES {
            return Err(format!(
                "工作区文件总大小超过 {}MB 导出上限。",
                MAX_EXPORT_ZIP_BYTES / (1024 * 1024)
            ));
        }
        let rel_slash = rel.to_string_lossy().replace('\\', "/");
        zip.start_file(rel_slash, options)
            .map_err(|e| e.to_string())?;
        let data = fs::read(path).map_err(|e| e.to_string())?;
        zip.write_all(&data).map_err(|e| e.to_string())?;
    }

    zip.finish().map_err(|e| e.to_string())?;
    Ok(buf.into_inner())
}
