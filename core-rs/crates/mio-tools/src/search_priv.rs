//! `workenv_glob` / `workenv_grep` 共用过滤、匹配格式化与特权文件桥回退实现（自 `search.rs` 拆出守行数门禁）。

use crate::platform::{PrivilegedDirEntry, PrivilegedFileBackend};
use crate::registry::ToolResult;
use globset::{GlobBuilder, GlobMatcher};
use regex::Regex;
use std::collections::{HashSet, VecDeque};
use std::path::{Path, PathBuf};
use std::time::SystemTime;
use tokio_util::sync::CancellationToken;

pub(crate) const HARD_CAP: usize = 1000;
pub(crate) const MAX_PRIV_GREP_FILE_BYTES: usize = 2 * 1024 * 1024;
use crate::search::MAX_GREP_LINE_CHARS;
const MAX_PRIV_WALK_DIRS: usize = 400;
const MAX_PRIV_WALK_FILES: usize = 2000;

#[derive(Clone)]
pub(crate) struct GrepConfig {
    pub output_mode: String,
    pub multiline: bool,
    pub include_hidden: bool,
    pub no_ignore: bool,
    pub show_line_numbers: bool,
    pub ctx_before: usize,
    pub ctx_after: usize,
    pub head_limit: usize,
    pub offset: usize,
    pub type_exts: Option<&'static [&'static str]>,
}

pub(crate) struct GrepOutcome {
    pub results: Vec<String>,
    pub io_errors: usize,
    pub first_err: Option<String>,
    pub skipped_large: Vec<String>,
    pub files_scanned: usize,
}

pub(crate) fn type_filter_extensions(raw: &str) -> Option<&'static [&'static str]> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "rs" | "rust" => Some(&["rs"]),
        "kt" | "kts" | "kotlin" => Some(&["kt", "kts"]),
        "java" => Some(&["java"]),
        "ts" | "typescript" => Some(&["ts", "tsx", "mts", "cts"]),
        "js" | "javascript" => Some(&["js", "jsx", "mjs", "cjs"]),
        "py" | "python" => Some(&["py", "pyi"]),
        "json" => Some(&["json", "jsonl", "jsonc"]),
        "md" | "markdown" => Some(&["md", "mdx", "markdown"]),
        "toml" => Some(&["toml"]),
        "yaml" | "yml" => Some(&["yaml", "yml"]),
        "xml" => Some(&["xml"]),
        "html" | "htm" => Some(&["html", "htm"]),
        "css" => Some(&["css", "scss", "less"]),
        "sh" | "bash" | "shell" => Some(&["sh", "bash", "zsh"]),
        "c" => Some(&["c", "h"]),
        "cpp" | "cxx" | "cc" => Some(&["cpp", "cxx", "cc", "hpp", "hxx", "h"]),
        "go" => Some(&["go"]),
        "sql" => Some(&["sql"]),
        _ => None,
    }
}

pub(crate) fn matches_type_filter(path: &Path, type_ext: Option<&[&str]>) -> bool {
    let Some(exts) = type_ext else {
        return true;
    };
    let Some(ext) = path.extension().and_then(|e| e.to_str()) else {
        return false;
    };
    exts.iter().any(|e| e.eq_ignore_ascii_case(ext))
}

pub(crate) fn compile_glob_matcher(pattern: &str) -> Result<GlobMatcher, String> {
    let mut norm = pattern.trim().replace('\\', "/");
    loop {
        if let Some(rest) = norm.strip_prefix("./") {
            norm = rest.to_string();
        } else if let Some(rest) = norm.strip_prefix('/') {
            norm = rest.to_string();
        } else {
            break;
        }
    }
    let full = if norm.contains('/') {
        norm
    } else {
        format!("**/{norm}")
    };
    GlobBuilder::new(&full)
        .literal_separator(true)
        .build()
        .map(|g| g.compile_matcher())
        .map_err(|e| format!("无效的 glob 模式：{e}"))
}

/// 预计算目录根缓存，消除 `workenv_glob`/`workenv_grep` 遍历循环中的 O(N) `fs::canonicalize` 风暴。
pub(crate) struct RelRootCache {
    clean: PathBuf,
    canon: Option<PathBuf>,
}

impl RelRootCache {
    pub(crate) fn new(root: &Path) -> Self {
        let clean = crate::workenv_priv::strip_windows_verbatim_prefix(root.to_path_buf());
        let canon = std::fs::canonicalize(root)
            .ok()
            .map(crate::workenv_priv::strip_windows_verbatim_prefix)
            .filter(|c| c != &clean);
        Self { clean, canon }
    }

    pub(crate) fn format_rel(&self, path: &Path) -> String {
        let clean_path = crate::workenv_priv::strip_windows_verbatim_prefix(path.to_path_buf());
        if let Ok(rel) = clean_path.strip_prefix(&self.clean) {
            return rel.to_string_lossy().replace('\\', "/");
        }
        if let Some(ref canon_clean) = self.canon {
            if let Ok(rel) = clean_path.strip_prefix(canon_clean) {
                return rel.to_string_lossy().replace('\\', "/");
            }
        }
        clean_path.to_string_lossy().replace('\\', "/")
    }
}

pub(crate) fn format_rel_display(path: &Path, root: &Path) -> String {
    RelRootCache::new(root).format_rel(path)
}

/// 统一 glob 匹配（零重复 canonicalize）：优先匹配相对起始目录 `start_cache`，同时兼容相对工作区根 `root_cache`。
pub(crate) fn matches_glob_cached(
    matcher: &GlobMatcher,
    entry_path: &Path,
    start_cache: &RelRootCache,
    root_cache: &RelRootCache,
) -> bool {
    let rel_start = start_cache.format_rel(entry_path);
    if matcher.is_match(&rel_start) {
        return true;
    }
    let rel_root = root_cache.format_rel(entry_path);
    rel_root != rel_start && matcher.is_match(&rel_root)
}

pub(crate) fn is_hidden_name(name: &str) -> bool {
    name.starts_with('.') && name != "." && name != ".."
}

pub(crate) fn format_glob_result(
    mut hits: Vec<(String, SystemTime)>,
    pattern: &str,
    offset: usize,
    head_limit: usize,
    io_errors: usize,
    first_err: Option<&str>,
    via_priv: bool,
) -> ToolResult {
    hits.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    let total = hits.len();
    let suffix = build_warning_suffix(io_errors, first_err, &[], via_priv);
    if total == 0 {
        return ToolResult::ok(format!("未找到匹配 `{pattern}` 的文件。{suffix}"));
    }
    let page: Vec<String> = hits
        .into_iter()
        .skip(offset)
        .take(head_limit)
        .map(|(p, _)| p)
        .collect();
    if page.is_empty() {
        return ToolResult::ok(format!(
            "offset={offset} 超出匹配范围（共 {total} 个文件）。{suffix}"
        ));
    }
    ToolResult::ok(format!(
        "共命中 {total} 个文件（显示 {}-{}）：\n{}{suffix}",
        offset + 1,
        offset + page.len(),
        page.join("\n")
    ))
}

pub(crate) fn grep_text_into(
    rel_path: &str,
    text: &str,
    rx: &Regex,
    cfg: &GrepConfig,
    collect_cap: usize,
    out: &mut Vec<String>,
) {
    match cfg.output_mode.trim().to_ascii_lowercase().as_str() {
        "files_with_matches" => {
            if rx.is_match(text) {
                out.push(rel_path.to_string());
            }
        }
        "count" => {
            let c = if cfg.multiline {
                rx.find_iter(text).count()
            } else {
                text.lines().filter(|l| rx.is_match(l)).count()
            };
            if c > 0 {
                out.push(format!("{rel_path}: {c}"));
            }
        }
        _ => {
            let lines: Vec<&str> = text.lines().collect();
            let mut matched_indices: Vec<usize> = Vec::new();
            if cfg.multiline {
                for m in rx.find_iter(text) {
                    let start_line = text[..m.start()].bytes().filter(|&b| b == b'\n').count();
                    let end_line = text[..m.end()].bytes().filter(|&b| b == b'\n').count();
                    for idx in start_line..=end_line.min(lines.len().saturating_sub(1)) {
                        if matched_indices.last().copied() != Some(idx) {
                            matched_indices.push(idx);
                        }
                    }
                }
            } else {
                for (idx, line) in lines.iter().enumerate() {
                    if rx.is_match(line) {
                        matched_indices.push(idx);
                    }
                }
            }
            let mut emitted_up_to: Option<usize> = None;
            for idx in matched_indices {
                if out.len() >= collect_cap {
                    break;
                }
                let lo = idx.saturating_sub(cfg.ctx_before);
                let hi = (idx + cfg.ctx_after).min(lines.len().saturating_sub(1));
                for (cur, line_text) in lines.iter().enumerate().take(hi + 1).skip(lo) {
                    if emitted_up_to.is_some_and(|prev| cur <= prev) {
                        continue;
                    }
                    let sep = if cur == idx { ":" } else { "-" };
                    let shown = truncate_grep_line(line_text);
                    if cfg.show_line_numbers {
                        out.push(format!("{rel_path}{sep}{}{sep} {shown}", cur + 1));
                    } else {
                        out.push(format!("{rel_path}{sep} {shown}"));
                    }
                    emitted_up_to = Some(cur);
                    if out.len() >= collect_cap {
                        break;
                    }
                }
            }
        }
    }
}

fn truncate_grep_line(line: &str) -> String {
    if line.chars().count() > MAX_GREP_LINE_CHARS {
        let head: String = line.chars().take(MAX_GREP_LINE_CHARS).collect();
        format!("{head}...（行截断）")
    } else {
        line.to_string()
    }
}

pub(crate) fn format_grep_result(
    outcome: GrepOutcome,
    cfg: &GrepConfig,
    via_priv: bool,
) -> ToolResult {
    let suffix = build_warning_suffix(
        outcome.io_errors,
        outcome.first_err.as_deref(),
        &outcome.skipped_large,
        via_priv,
    );
    if outcome.results.is_empty() {
        return ToolResult::ok(format!("未找到匹配内容。{suffix}"));
    }
    let page: Vec<String> = outcome
        .results
        .into_iter()
        .skip(cfg.offset)
        .take(cfg.head_limit)
        .collect();
    if page.is_empty() {
        return ToolResult::ok(format!("offset={} 超出匹配范围。{suffix}", cfg.offset));
    }
    ToolResult::ok(format!("{}{suffix}", page.join("\n")))
}

fn build_warning_suffix(
    io_errors: usize,
    first_err: Option<&str>,
    skipped_large: &[String],
    via_priv: bool,
) -> String {
    let mut notes = Vec::new();
    if via_priv {
        notes.push("（经特权文件通道扫描）".to_string());
    }
    if !skipped_large.is_empty() {
        let preview = skipped_large
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join(", ");
        notes.push(format!(
            "⚠️ 已跳过 {} 个超大文件（{}）",
            skipped_large.len(),
            preview
        ));
    }
    if io_errors > 0 {
        notes.push(format!(
            "⚠️ 另有 {io_errors} 个路径因权限/IO 失败跳过（首错：{}）",
            first_err.unwrap_or("未知")
        ));
    }
    if notes.is_empty() {
        String::new()
    } else {
        format!("\n{}", notes.join("\n"))
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) async fn priv_glob(
    backend: &dyn PrivilegedFileBackend,
    start_dir: &Path,
    root: &Path,
    matcher: &GlobMatcher,
    pattern: &str,
    include_hidden: bool,
    offset: usize,
    head_limit: usize,
    cancel: &CancellationToken,
) -> ToolResult {
    let start_cache = RelRootCache::new(start_dir);
    let root_cache = RelRootCache::new(root);
    let mut queue = VecDeque::new();
    let mut visited_dirs: HashSet<String> = HashSet::new();
    visited_dirs.insert(start_dir.to_string_lossy().replace('\\', "/"));
    queue.push_back(start_dir.to_path_buf());
    let mut hits = Vec::new();
    let mut dirs_visited = 0usize;
    let mut io_errors = 0usize;
    let mut first_err: Option<String> = None;

    while let Some(dir) = queue.pop_front() {
        if cancel.is_cancelled() {
            return ToolResult::err("搜索已取消。");
        }
        if dirs_visited >= MAX_PRIV_WALK_DIRS || hits.len() >= HARD_CAP {
            break;
        }
        dirs_visited += 1;
        let entries = match backend.list_dir(&dir.to_string_lossy(), 500).await {
            Ok(e) => e,
            Err(e) => {
                io_errors += 1;
                if first_err.is_none() {
                    first_err = Some(e);
                }
                continue;
            }
        };
        for item in entries {
            if mio_model::is_git_dir_name(&item.name)
                || (!include_hidden && is_hidden_name(&item.name))
            {
                continue;
            }
            let child = dir.join(&item.name);
            if item.is_dir {
                let key = std::fs::canonicalize(&child)
                    .unwrap_or_else(|_| child.clone())
                    .to_string_lossy()
                    .replace('\\', "/");
                if visited_dirs.insert(key) {
                    queue.push_back(child);
                }
            } else if matches_glob_cached(matcher, &child, &start_cache, &root_cache) {
                let rel_path = root_cache.format_rel(&child);
                hits.push((rel_path, SystemTime::UNIX_EPOCH));
            }
        }
    }
    if hits.is_empty() && io_errors > 0 && dirs_visited <= io_errors {
        return ToolResult::err(format!(
            "特权通道扫描目录失败：{}",
            first_err.unwrap_or_else(|| "未知错误".into())
        ));
    }
    format_glob_result(
        hits,
        pattern,
        offset,
        head_limit,
        io_errors,
        first_err.as_deref(),
        true,
    )
}

pub(crate) async fn priv_grep(
    backend: &dyn PrivilegedFileBackend,
    start: &Path,
    root: &Path,
    rx: &Regex,
    glob_matcher: Option<&GlobMatcher>,
    cfg: &GrepConfig,
    cancel: &CancellationToken,
) -> ToolResult {
    let start_cache = RelRootCache::new(start);
    let root_cache = RelRootCache::new(root);
    let mut out = GrepOutcome {
        results: Vec::new(),
        io_errors: 0,
        first_err: None,
        skipped_large: Vec::new(),
        files_scanned: 0,
    };
    let collect_cap = cfg.offset.saturating_add(cfg.head_limit).min(HARD_CAP);
    let start_str = start.to_string_lossy().to_string();

    match backend.list_dir(&start_str, 500).await {
        Ok(root_entries) => {
            let mut queue: VecDeque<(PathBuf, Option<Vec<PrivilegedDirEntry>>)> = VecDeque::new();
            let mut visited_dirs: HashSet<String> = HashSet::new();
            visited_dirs.insert(start.to_string_lossy().replace('\\', "/"));
            queue.push_back((start.to_path_buf(), Some(root_entries)));
            let mut dirs_visited = 0usize;
            while let Some((dir, preloaded)) = queue.pop_front() {
                if cancel.is_cancelled() {
                    return ToolResult::err("搜索已取消。");
                }
                if dirs_visited >= MAX_PRIV_WALK_DIRS
                    || out.files_scanned >= MAX_PRIV_WALK_FILES
                    || out.results.len() >= collect_cap
                {
                    break;
                }
                dirs_visited += 1;
                let entries = match preloaded {
                    Some(e) => e,
                    None => match backend.list_dir(&dir.to_string_lossy(), 500).await {
                        Ok(e) => e,
                        Err(e) => {
                            out.io_errors += 1;
                            if out.first_err.is_none() {
                                out.first_err = Some(e);
                            }
                            continue;
                        }
                    },
                };
                for item in entries {
                    if cancel.is_cancelled() {
                        return ToolResult::err("搜索已取消。");
                    }
                    if out.files_scanned >= MAX_PRIV_WALK_FILES || out.results.len() >= collect_cap
                    {
                        break;
                    }
                    if mio_model::is_git_dir_name(&item.name)
                        || (!cfg.include_hidden && is_hidden_name(&item.name))
                    {
                        continue;
                    }
                    let child = dir.join(&item.name);
                    if item.is_dir {
                        let key = std::fs::canonicalize(&child)
                            .unwrap_or_else(|_| child.clone())
                            .to_string_lossy()
                            .replace('\\', "/");
                        if visited_dirs.insert(key) {
                            queue.push_back((child, None));
                        }
                        continue;
                    }
                    if !matches_type_filter(&child, cfg.type_exts) {
                        continue;
                    }
                    let rel_path = root_cache.format_rel(&child);
                    if let Some(m) = glob_matcher {
                        if !matches_glob_cached(m, &child, &start_cache, &root_cache) {
                            continue;
                        }
                    }
                    if item.size > MAX_PRIV_GREP_FILE_BYTES as u64 {
                        out.skipped_large.push(rel_path);
                        continue;
                    }
                    match backend
                        .read_bytes(&child.to_string_lossy(), MAX_PRIV_GREP_FILE_BYTES)
                        .await
                    {
                        Ok((bytes, _)) => {
                            if bytes.iter().take(4096).any(|&b| b == 0) {
                                continue;
                            }
                            if let Ok(text) = std::str::from_utf8(&bytes) {
                                out.files_scanned += 1;
                                grep_text_into(
                                    &rel_path,
                                    text,
                                    rx,
                                    cfg,
                                    collect_cap,
                                    &mut out.results,
                                );
                            }
                        }
                        Err(e) => {
                            out.io_errors += 1;
                            if out.first_err.is_none() {
                                out.first_err = Some(format!("{rel_path}: {e}"));
                            }
                        }
                    }
                }
            }
        }
        Err(list_err) => match backend.read_bytes(&start_str, MAX_PRIV_GREP_FILE_BYTES).await {
            Ok((bytes, total)) => {
                let rel_path = format_rel_display(start, root);
                if total > MAX_PRIV_GREP_FILE_BYTES as u64 {
                    out.skipped_large.push(rel_path);
                } else if !bytes.iter().take(4096).any(|&b| b == 0) {
                    let text = String::from_utf8_lossy(&bytes);
                    out.files_scanned = 1;
                    grep_text_into(&rel_path, &text, rx, cfg, collect_cap, &mut out.results);
                }
            }
            Err(read_err) => {
                return ToolResult::err(format!(
                    "特权通道搜索路径失败（dir: {list_err}; file: {read_err}）。"
                ));
            }
        },
    }

    format_grep_result(out, cfg, true)
}
