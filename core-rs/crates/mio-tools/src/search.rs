use crate::registry::{
    arg_bool, arg_str, arg_usize, opt_positive_usize, resolve_safe_path, Tool, ToolCallContext,
    ToolResult,
};
use crate::workenv_files::is_likely_binary;
use async_trait::async_trait;
use globset::GlobBuilder;
use ignore::WalkBuilder;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use regex::RegexBuilder;
use serde_json::{json, Map, Value};
use std::fs;
use std::time::SystemTime;

const DEFAULT_HEAD_LIMIT: usize = 200;
const HARD_CAP: usize = 1000;
const MAX_GREP_FILE_BYTES: u64 = 16 * 1024 * 1024;
const MAX_GREP_LINE_CHARS: usize = 500;

// ---- workenv_glob（基于 ripgrep 同源 ignore + globset）----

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
                    "path": { "type": "string", "description": "起始子目录（相对工作区，省略 = 根目录）" },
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
        let Some(pattern) = arg_str(args, "pattern") else {
            return ToolResult::err("缺少模式参数 pattern。");
        };
        let rel = arg_str(args, "path").unwrap_or("");
        let start_dir = match resolve_safe_path(&ctx.workspace_root, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let include_hidden = arg_bool(args, "hidden");
        let no_ignore = arg_bool(args, "no_ignore");
        let head_limit = opt_positive_usize(args, "head_limit")
            .unwrap_or(DEFAULT_HEAD_LIMIT)
            .clamp(1, HARD_CAP);
        let offset = arg_usize(args, "offset").unwrap_or(0);
        let pat_owned = pattern.to_string();
        let root = ctx.workspace_root.clone();

        tokio::task::spawn_blocking(move || {
            let match_full = pat_owned.contains('/');
            let glob_pattern = if match_full {
                pat_owned.clone()
            } else {
                format!("**/{pat_owned}")
            };
            let matcher = match GlobBuilder::new(&glob_pattern)
                .literal_separator(false)
                .build()
            {
                Ok(g) => g.compile_matcher(),
                Err(e) => return ToolResult::err(format!("无效的 glob 模式：{e}")),
            };

            let mut walker = WalkBuilder::new(&start_dir);
            walker
                .hidden(!include_hidden)
                .git_ignore(!no_ignore)
                .git_global(!no_ignore)
                .git_exclude(!no_ignore)
                .filter_entry(|e| e.file_name().to_str() != Some(".git"));

            let mut hits: Vec<(String, SystemTime)> = Vec::new();
            for entry in walker.build().flatten() {
                if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
                    continue;
                }
                let rel_path = entry
                    .path()
                    .strip_prefix(&root)
                    .unwrap_or(entry.path())
                    .to_string_lossy()
                    .replace('\\', "/");
                if matcher.is_match(&rel_path) {
                    let mtime = entry
                        .metadata()
                        .ok()
                        .and_then(|m| m.modified().ok())
                        .unwrap_or(SystemTime::UNIX_EPOCH);
                    hits.push((rel_path, mtime));
                }
            }
            hits.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
            let total = hits.len();
            if total == 0 {
                return ToolResult::ok(format!("未找到匹配 `{pat_owned}` 的文件。"));
            }
            let page: Vec<String> = hits
                .into_iter()
                .skip(offset)
                .take(head_limit)
                .map(|(p, _)| p)
                .collect();
            ToolResult::ok(format!(
                "共命中 {total} 个文件（显示 {}-{}）：\n{}",
                offset + 1,
                offset + page.len(),
                page.join("\n")
            ))
        })
        .await
        .unwrap_or_else(|e| ToolResult::err(e.to_string()))
    }
}

// ---- workenv_grep（基于 ignore + regex 的高速内容检索）----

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
            description: "在工作区文本文件中高速搜索内容（遵循 .gitignore、自动跳过二进制与 .git，支持正则/大小写不敏感/glob 过滤）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "pattern": { "type": "string", "description": "搜索正则或字面量" },
                    "path": { "type": "string", "description": "起始目录或文件（相对工作区）" },
                    "glob": { "type": "string", "description": "限定文件 glob，如 *.rs" },
                    "case_insensitive": { "type": "boolean", "description": "是否忽略大小写" },
                    "fixed_strings": { "type": "boolean", "description": "是否按字面量匹配" },
                    "output_mode": { "type": "string", "enum": ["content", "files_with_matches", "count"] },
                    "head_limit": { "type": "integer", "description": "最多返回条数（默认 200）" }
                },
                "required": ["pattern"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(pattern) = arg_str(args, "pattern") else {
            return ToolResult::err("缺少搜索参数 pattern。");
        };
        let rel = arg_str(args, "path").unwrap_or("");
        let start = match resolve_safe_path(&ctx.workspace_root, rel) {
            Ok(p) => p,
            Err(e) => return ToolResult::err(e),
        };
        let glob_filter = arg_str(args, "glob").map(ToOwned::to_owned);
        let case_insensitive = arg_bool(args, "case_insensitive");
        let fixed_strings = arg_bool(args, "fixed_strings");
        let output_mode = arg_str(args, "output_mode").unwrap_or("content").to_string();
        let head_limit = opt_positive_usize(args, "head_limit")
            .unwrap_or(DEFAULT_HEAD_LIMIT)
            .clamp(1, HARD_CAP);
        let pat_str = if fixed_strings {
            regex::escape(pattern)
        } else {
            pattern.to_string()
        };
        let root = ctx.workspace_root.clone();

        tokio::task::spawn_blocking(move || {
            let rx = match RegexBuilder::new(&pat_str)
                .case_insensitive(case_insensitive)
                .build()
            {
                Ok(r) => r,
                Err(e) => return ToolResult::err(format!("无效的搜索正则：{e}")),
            };
            let glob_matcher = match glob_filter {
                Some(g) => {
                    let full = if g.contains('/') { g } else { format!("**/{g}") };
                    match GlobBuilder::new(&full).literal_separator(false).build() {
                        Ok(compiled) => Some(compiled.compile_matcher()),
                        Err(e) => return ToolResult::err(format!("无效的 glob 过滤：{e}")),
                    }
                }
                None => None,
            };

            let mut walker = WalkBuilder::new(&start);
            walker
                .hidden(true)
                .git_ignore(true)
                .filter_entry(|e| e.file_name().to_str() != Some(".git"));

            let mut out = Vec::new();
            for entry in walker.build().flatten() {
                if out.len() >= head_limit {
                    break;
                }
                if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
                    continue;
                }
                let p = entry.path();
                if entry.metadata().map(|m| m.len()).unwrap_or(0) > MAX_GREP_FILE_BYTES {
                    continue;
                }
                let rel_path = p
                    .strip_prefix(&root)
                    .unwrap_or(p)
                    .to_string_lossy()
                    .replace('\\', "/");
                if let Some(ref m) = glob_matcher {
                    if !m.is_match(&rel_path) {
                        continue;
                    }
                }
                if is_likely_binary(p) {
                    continue;
                }
                let Ok(text) = fs::read_to_string(p) else {
                    continue;
                };
                match output_mode.as_str() {
                    "files_with_matches" => {
                        if rx.is_match(&text) {
                            out.push(rel_path);
                        }
                    }
                    "count" => {
                        let c = text.lines().filter(|l| rx.is_match(l)).count();
                        if c > 0 {
                            out.push(format!("{rel_path}: {c}"));
                        }
                    }
                    _ => {
                        for (idx, line) in text.lines().enumerate() {
                            if rx.is_match(line) {
                                let shown = if line.chars().count() > MAX_GREP_LINE_CHARS {
                                    let head: String = line.chars().take(MAX_GREP_LINE_CHARS).collect();
                                    format!("{head}...（行截断）")
                                } else {
                                    line.to_string()
                                };
                                out.push(format!("{rel_path}:{}: {shown}", idx + 1));
                                if out.len() >= head_limit {
                                    break;
                                }
                            }
                        }
                    }
                }
            }
            if out.is_empty() {
                ToolResult::ok("未找到匹配内容。")
            } else {
                ToolResult::ok(out.join("\n"))
            }
        })
        .await
        .unwrap_or_else(|e| ToolResult::err(e.to_string()))
    }
}
