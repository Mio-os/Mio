use crate::registry::{
    arg_bool, arg_str, arg_usize, opt_positive_usize, Tool, ToolCallContext, ToolResult,
};
use crate::search_priv::{
    compile_glob_matcher, format_glob_result, format_grep_result, format_rel_display,
    grep_text_into, matches_glob_cached, matches_type_filter, priv_glob, priv_grep,
    type_filter_extensions, GrepConfig, GrepOutcome, RelRootCache, HARD_CAP,
};
use crate::workenv_files::is_likely_binary;
use crate::workenv_priv::{active_privileged, resolve_tool_path};
use async_trait::async_trait;
use globset::GlobMatcher;
use ignore::WalkBuilder;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use regex::{Regex, RegexBuilder};
use serde_json::{json, Map, Value};
use std::fs;
use std::io::ErrorKind;
use std::path::Path;
use std::time::SystemTime;

const DEFAULT_HEAD_LIMIT: usize = 200;
const MAX_GREP_FILE_BYTES: u64 = 16 * 1024 * 1024;
const MAX_GREP_PATTERN_BYTES: usize = 2048;
const MAX_GREP_REGEX_SIZE_BYTES: usize = 1024 * 1024;
const MAX_GLOB_VISITED_FILES: usize = 200_000;
const MAX_GLOB_HITS: usize = 50_000;
pub(crate) const MAX_GREP_LINE_CHARS: usize = 500;

// ---- workenv_glob（基于 ripgrep 同源 ignore + globset，带权限报错透传与特权桥回退）----

pub struct WorkEnvGlobTool;

#[async_trait]
impl Tool for WorkEnvGlobTool {
    fn name(&self) -> &str {
        "workenv_glob"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 glob 模式高速查找工作区文件（遵循 .gitignore 且自动跳过 .git，按修改时间倒序返回）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "pattern": { "type": "string", "description": "glob 模式，如 *.rs、src/**/*.ts" },
                    "path": { "type": "string", "description": "起始目录（相对工作区或已授权目录，省略 = 工作区根目录）" },
                    "hidden": { "type": "boolean", "description": "是否包含隐藏文件（默认 false）" },
                    "no_ignore": { "type": "boolean", "description": "是否忽略 .gitignore（默认 false）" },
                    "head_limit": { "type": "integer", "description": "单次返回条数上限" },
                    "offset": { "type": "integer", "description": "跳过前 N 条" }
                },
                "required": ["pattern"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("搜索已取消。");
        }
        let Some(pattern) = arg_str(args, "pattern") else {
            return ToolResult::err("缺少模式参数 pattern。");
        };
        let rel = arg_str(args, "path").unwrap_or("");
        let start_dir = match resolve_tool_path(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let include_hidden = arg_bool(args, "hidden");
        let no_ignore = arg_bool(args, "no_ignore");
        let head_limit = opt_positive_usize(args, "head_limit")
            .unwrap_or(DEFAULT_HEAD_LIMIT)
            .clamp(1, HARD_CAP);
        let offset = arg_usize(args, "offset").unwrap_or(0);
        let matcher = match compile_glob_matcher(pattern) {
            Ok(m) => m,
            Err(e) => return ToolResult::err(e),
        };
        let pat_owned = pattern.to_string();
        let root = ctx.workspace_root.clone();
        let start_bg = start_dir.clone();
        let matcher_bg = matcher.clone();
        let cancel_bg = ctx.cancel.clone();

        let local = tokio::task::spawn_blocking(move || -> Result<GlobOutcome, String> {
            let meta = fs::metadata(&start_bg)
                .map_err(|e| format!("无法访问目录：{}（{e}）", start_bg.display()))?;
            if !meta.is_dir() {
                return Err(format!("目标路径不是目录：{}", start_bg.display()));
            }
            let mut walker = WalkBuilder::new(&start_bg);
            walker
                .hidden(!include_hidden)
                .git_ignore(!no_ignore)
                .git_global(!no_ignore)
                .git_exclude(!no_ignore)
                .filter_entry(|e| !e.file_name().to_str().is_some_and(mio_model::is_git_dir_name));

            let start_cache = RelRootCache::new(&start_bg);
            let root_cache = RelRootCache::new(&root);
            let mut hits: Vec<(String, SystemTime)> = Vec::new();
            let mut io_errors = 0usize;
            let mut first_err: Option<String> = None;
            let mut visited_files = 0usize;
            let mut ticks = 0usize;
            for entry_res in walker.build() {
                ticks += 1;
                if ticks & 63 == 0 && cancel_bg.is_cancelled() {
                    return Err("搜索已取消。".to_string());
                }
                if visited_files >= MAX_GLOB_VISITED_FILES || hits.len() >= MAX_GLOB_HITS {
                    break;
                }
                let entry = match entry_res {
                    Ok(e) => e,
                    Err(e) => {
                        io_errors += 1;
                        if first_err.is_none() {
                            first_err = Some(e.to_string());
                        }
                        continue;
                    }
                };
                if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
                    continue;
                }
                visited_files += 1;
                if matches_glob_cached(&matcher_bg, entry.path(), &start_cache, &root_cache) {
                    let rel_path = root_cache.format_rel(entry.path());
                    let mtime = entry
                        .metadata()
                        .ok()
                        .and_then(|m| m.modified().ok())
                        .unwrap_or(SystemTime::UNIX_EPOCH);
                    hits.push((rel_path, mtime));
                }
            }
            Ok(GlobOutcome {
                hits,
                io_errors,
                first_err,
                visited_files,
            })
        })
        .await;

        match local {
            Ok(Ok(outcome)) => {
                if ctx.cancel.is_cancelled() {
                    return ToolResult::err("搜索已取消。");
                }
                if outcome.hits.is_empty() && outcome.visited_files == 0 && outcome.io_errors > 0 {
                    if let Some(priv_fs) = active_privileged(ctx) {
                        return priv_glob(
                            priv_fs.as_ref(),
                            &start_dir,
                            &ctx.workspace_root,
                            &matcher,
                            &pat_owned,
                            include_hidden,
                            offset,
                            head_limit,
                            &ctx.cancel,
                        )
                        .await;
                    }
                    return ToolResult::err(format!(
                        "扫描目录失败（共 {} 处权限/IO 异常，首错：{}）。",
                        outcome.io_errors,
                        outcome.first_err.unwrap_or_default()
                    ));
                }
                format_glob_result(
                    outcome.hits,
                    &pat_owned,
                    offset,
                    head_limit,
                    outcome.io_errors,
                    outcome.first_err.as_deref(),
                    false,
                )
            }
            Ok(Err(err_msg)) => {
                if ctx.cancel.is_cancelled() {
                    return ToolResult::err("搜索已取消。");
                }
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_glob(
                        priv_fs.as_ref(),
                        &start_dir,
                        &ctx.workspace_root,
                        &matcher,
                        &pat_owned,
                        include_hidden,
                        offset,
                        head_limit,
                        &ctx.cancel,
                    )
                    .await;
                }
                ToolResult::err(err_msg)
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

struct GlobOutcome {
    hits: Vec<(String, SystemTime)>,
    io_errors: usize,
    first_err: Option<String>,
    visited_files: usize,
}

// ---- workenv_grep（基于 ignore + regex，对齐 JVM 参数集 + 权限显式报错 + 特权桥回退）----

pub struct WorkEnvGrepTool;

#[async_trait]
impl Tool for WorkEnvGrepTool {
    fn name(&self) -> &str {
        "workenv_grep"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在工作区文本文件中高速搜索内容（遵循 .gitignore、自动跳过二进制与 .git；支持单文件或目录、正则/字面量、大小写不敏感、多行匹配、上下文行、语言类型与 glob 过滤）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "pattern": { "type": "string", "description": "搜索正则或字面量" },
                    "path": { "type": "string", "description": "起始目录或单文件路径（相对工作区或已授权目录，省略 = 工作区根目录）" },
                    "glob": { "type": "string", "description": "限定文件 glob，如 *.rs、*.kt" },
                    "type": { "type": "string", "description": "按语言类型过滤，如 rs / kt / java / ts / py / json / md" },
                    "ignore_case": { "type": "boolean", "description": "是否忽略大小写（默认 false）" },
                    "case_insensitive": { "type": "boolean", "description": "ignore_case 兼容别名" },
                    "fixed_strings": { "type": "boolean", "description": "是否按纯字面量匹配（默认 false）" },
                    "multiline": { "type": "boolean", "description": "是否启用跨行正则匹配（默认 false）" },
                    "hidden": { "type": "boolean", "description": "是否包含隐藏文件/目录（默认 false，始终跳过 .git）" },
                    "no_ignore": { "type": "boolean", "description": "是否忽略 .gitignore（默认 false，始终跳过 .git）" },
                    "output_mode": { "type": "string", "enum": ["content", "files_with_matches", "count"] },
                    "context": { "type": "integer", "description": "content 模式前后各附带 N 行上下文" },
                    "context_before": { "type": "integer", "description": "content 模式前附带 N 行上下文" },
                    "context_after": { "type": "integer", "description": "content 模式后附带 N 行上下文" },
                    "show_line_numbers": { "type": "boolean", "description": "content 模式是否显示行号（默认 true）" },
                    "head_limit": { "type": "integer", "description": "最多返回条数（默认 200，上限 1000）" },
                    "offset": { "type": "integer", "description": "跳过前 N 条匹配结果（翻页，默认 0）" }
                },
                "required": ["pattern"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("搜索已取消。");
        }
        let Some(pattern) = arg_str(args, "pattern") else {
            return ToolResult::err("缺少搜索参数 pattern。");
        };
        if pattern.len() > MAX_GREP_PATTERN_BYTES {
            return ToolResult::err(format!(
                "搜索模式过长（{} 字节，上限 {} 字节）。",
                pattern.len(),
                MAX_GREP_PATTERN_BYTES
            ));
        }
        let rel = arg_str(args, "path").unwrap_or("");
        let start = match resolve_tool_path(ctx, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let glob_matcher = match arg_str(args, "glob") {
            Some(g) => match compile_glob_matcher(g) {
                Ok(m) => Some(m),
                Err(e) => return ToolResult::err(e),
            },
            None => None,
        };
        let type_exts = match arg_str(args, "type") {
            Some(t) => match type_filter_extensions(t) {
                Some(exts) => Some(exts),
                None => return ToolResult::err(format!("不支持的文件类型过滤 type={t}（支持 rs/kt/java/ts/js/py/json/md/toml/yaml/xml/html/css/sh/c/cpp/go/sql）。")),
            },
            None => None,
        };
        let ignore_case = arg_bool(args, "ignore_case") || arg_bool(args, "case_insensitive");
        let fixed_strings = arg_bool(args, "fixed_strings");
        let multiline = arg_bool(args, "multiline");
        let ctx_both = arg_usize(args, "context").unwrap_or(0).min(10);
        let cfg = GrepConfig {
            output_mode: arg_str(args, "output_mode")
                .map(|s| s.trim().to_ascii_lowercase())
                .unwrap_or_else(|| "content".to_string()),
            multiline,
            include_hidden: arg_bool(args, "hidden"),
            no_ignore: arg_bool(args, "no_ignore"),
            show_line_numbers: args
                .get("show_line_numbers")
                .and_then(Value::as_bool)
                .unwrap_or(true),
            ctx_before: arg_usize(args, "context_before").unwrap_or(ctx_both).min(10),
            ctx_after: arg_usize(args, "context_after").unwrap_or(ctx_both).min(10),
            head_limit: opt_positive_usize(args, "head_limit")
                .unwrap_or(DEFAULT_HEAD_LIMIT)
                .clamp(1, HARD_CAP),
            offset: arg_usize(args, "offset").unwrap_or(0),
            type_exts,
        };
        let pat_str = if fixed_strings {
            regex::escape(pattern)
        } else {
            pattern.to_string()
        };
        let rx = match RegexBuilder::new(&pat_str)
            .case_insensitive(ignore_case)
            .multi_line(multiline)
            .dot_matches_new_line(multiline)
            .size_limit(MAX_GREP_REGEX_SIZE_BYTES)
            .dfa_size_limit(MAX_GREP_REGEX_SIZE_BYTES)
            .build()
        {
            Ok(r) => r,
            Err(e) => return ToolResult::err(format!("无效的搜索正则：{e}")),
        };

        let root = ctx.workspace_root.clone();
        let start_bg = start.clone();
        let rx_bg = rx.clone();
        let glob_bg = glob_matcher.clone();
        let cfg_bg = cfg.clone();
        let cancel_bg = ctx.cancel.clone();

        let local = tokio::task::spawn_blocking(move || -> Result<GrepOutcome, String> {
            run_local_grep(&start_bg, &root, &rx_bg, glob_bg.as_ref(), &cfg_bg, &cancel_bg)
        })
        .await;

        match local {
            Ok(Ok(outcome)) => {
                if ctx.cancel.is_cancelled() {
                    return ToolResult::err("搜索已取消。");
                }
                if outcome.results.is_empty() && outcome.files_scanned == 0 && outcome.io_errors > 0
                {
                    if let Some(priv_fs) = active_privileged(ctx) {
                        return priv_grep(
                            priv_fs.as_ref(),
                            &start,
                            &ctx.workspace_root,
                            &rx,
                            glob_matcher.as_ref(),
                            &cfg,
                            &ctx.cancel,
                        )
                        .await;
                    }
                    return ToolResult::err(format!(
                        "搜索路径读取失败（共 {} 处权限/IO 异常，首错：{}）。",
                        outcome.io_errors,
                        outcome.first_err.unwrap_or_default()
                    ));
                }
                format_grep_result(outcome, &cfg, false)
            }
            Ok(Err(err_msg)) => {
                if ctx.cancel.is_cancelled() {
                    return ToolResult::err("搜索已取消。");
                }
                if let Some(priv_fs) = active_privileged(ctx) {
                    return priv_grep(
                        priv_fs.as_ref(),
                        &start,
                        &ctx.workspace_root,
                        &rx,
                        glob_matcher.as_ref(),
                        &cfg,
                        &ctx.cancel,
                    )
                    .await;
                }
                ToolResult::err(err_msg)
            }
            Err(e) => ToolResult::err(e.to_string()),
        }
    }
}

fn run_local_grep(
    start: &Path,
    root: &Path,
    rx: &Regex,
    glob_matcher: Option<&GlobMatcher>,
    cfg: &GrepConfig,
    cancel: &tokio_util::sync::CancellationToken,
) -> Result<GrepOutcome, String> {
    let meta = fs::metadata(start)
        .map_err(|e| format!("无法访问搜索路径：{}（{e}）", start.display()))?;
    let mut out = GrepOutcome {
        results: Vec::new(),
        io_errors: 0,
        first_err: None,
        skipped_large: Vec::new(),
        files_scanned: 0,
    };
    let collect_cap = cfg.offset.saturating_add(cfg.head_limit).min(HARD_CAP);

    if meta.is_file() {
        let rel_path = format_rel_display(start, root);
        if meta.len() > MAX_GREP_FILE_BYTES {
            out.skipped_large.push(rel_path);
            return Ok(out);
        }
        if is_likely_binary(start) {
            return Ok(out);
        }
        match read_grep_text_bounded(start, MAX_GREP_FILE_BYTES) {
            Ok(Some(text)) => {
                out.files_scanned = 1;
                grep_text_into(&rel_path, &text, rx, cfg, collect_cap, &mut out.results);
            }
            Ok(None) => {
                out.skipped_large.push(rel_path);
            }
            Err(e) if e.kind() == ErrorKind::InvalidData => {}
            Err(e) => return Err(format!("读取文件失败：{}（{e}）", start.display())),
        }
        return Ok(out);
    }

    let mut walker = WalkBuilder::new(start);
    walker
        .hidden(!cfg.include_hidden)
        .git_ignore(!cfg.no_ignore)
        .git_global(!cfg.no_ignore)
        .git_exclude(!cfg.no_ignore)
        .filter_entry(|e| !e.file_name().to_str().is_some_and(mio_model::is_git_dir_name));

    let start_cache = RelRootCache::new(start);
    let root_cache = RelRootCache::new(root);
    let mut ticks = 0usize;
    for entry_res in walker.build() {
        ticks += 1;
        if ticks & 63 == 0 && cancel.is_cancelled() {
            return Err("搜索已取消。".to_string());
        }
        if out.results.len() >= collect_cap {
            break;
        }
        let entry = match entry_res {
            Ok(e) => e,
            Err(e) => {
                out.io_errors += 1;
                if out.first_err.is_none() {
                    out.first_err = Some(e.to_string());
                }
                continue;
            }
        };
        if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
            continue;
        }
        let p = entry.path();
        if !matches_type_filter(p, cfg.type_exts) {
            continue;
        }
        let rel_path = root_cache.format_rel(p);
        if let Some(m) = glob_matcher {
            if !matches_glob_cached(m, p, &start_cache, &root_cache) {
                continue;
            }
        }
        if entry.metadata().map(|m| m.len()).unwrap_or(0) > MAX_GREP_FILE_BYTES {
            out.skipped_large.push(rel_path);
            continue;
        }
        if is_likely_binary(p) {
            continue;
        }
        match read_grep_text_bounded(p, MAX_GREP_FILE_BYTES) {
            Ok(Some(text)) => {
                out.files_scanned += 1;
                grep_text_into(&rel_path, &text, rx, cfg, collect_cap, &mut out.results);
            }
            Ok(None) => {
                out.skipped_large.push(rel_path);
            }
            Err(e) if e.kind() == ErrorKind::InvalidData => {}
            Err(e) => {
                out.io_errors += 1;
                if out.first_err.is_none() {
                    out.first_err = Some(format!("{rel_path}: {e}"));
                }
            }
        }
    }
    Ok(out)
}

fn read_grep_text_bounded(path: &Path, max_bytes: u64) -> std::io::Result<Option<String>> {
    use std::io::Read;
    let file = fs::File::open(path)?;
    let mut raw = Vec::new();
    file.take(max_bytes + 1).read_to_end(&mut raw)?;
    if raw.len() as u64 > max_bytes {
        return Ok(None);
    }
    String::from_utf8(raw)
        .map(Some)
        .map_err(|e| std::io::Error::new(ErrorKind::InvalidData, e))
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio_util::sync::CancellationToken;

    #[tokio::test]
    async fn grep_and_glob_respect_cancellation_and_pattern_caps() {
        let dir = std::env::temp_dir().join(format!("mio-search-test-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let cancel = CancellationToken::new();
        cancel.cancel();
        let ctx = ToolCallContext {
            workspace_root: dir.clone(),
            cancel,
            ..ToolCallContext::default()
        };
        let mut glob_args = Map::new();
        glob_args.insert("pattern".into(), Value::String("*".into()));
        let g = WorkEnvGlobTool.invoke(&glob_args, &ctx).await;
        assert!(g.is_error && g.text.contains("取消"));

        let mut grep_args = Map::new();
        grep_args.insert("pattern".into(), Value::String("abc".into()));
        let r = WorkEnvGrepTool.invoke(&grep_args, &ctx).await;
        assert!(r.is_error && r.text.contains("取消"));

        // 超长正则模式必须被前置拒绝
        let live_ctx = ToolCallContext {
            workspace_root: dir.clone(),
            ..ToolCallContext::default()
        };
        let mut huge_args = Map::new();
        huge_args.insert("pattern".into(), Value::String("a".repeat(MAX_GREP_PATTERN_BYTES + 1)));
        let huge = WorkEnvGrepTool.invoke(&huge_args, &live_ctx).await;
        assert!(huge.is_error && huge.text.contains("过长"));
        let _ = fs::remove_dir_all(&dir);
    }
}
