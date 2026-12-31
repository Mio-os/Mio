//! 统一渐进式技能目录拼装与路径/文本读取工具（从 `unified_skills.rs` 拆出）。

use crate::mcp_runtime::McpRuntimeManager;
use crate::node_stores::list_bundled_skills;
use crate::runner::normalize_mcp_server_id;
use crate::workspace_hooks::WorkspaceHooksManager;
use mio_model::UnifiedSkillItemDto;
use mio_plugin::PluginStore;
use mio_tools::{
    builtin_group_summary, parse_skill_frontmatter, resolve_safe_path, DeferredToolInfo,
    SkillStore, ToolRegistry, ToolSourceKind,
};
use std::collections::{BTreeMap, HashSet};
use std::fs;
use std::io::Read;
use std::path::Path;

pub(crate) const MAX_SKILL_FRONTMATTER_BYTES: usize = 64 * 1024;
pub(crate) const MAX_SKILL_FULL_BYTES: usize = 2 * 1024 * 1024;
pub(crate) const UNTRUSTED_PROJECT_SKILL_PROMPT_NOTE: &str =
    "[未信任项目技能，需用户在界面确认后方可加载]";
pub(crate) const UNTRUSTED_PROJECT_SKILL_CATALOG_DESC: &str =
    "[未信任] 需用户在界面确认后方可加载";

/// 拼装 Batch-1 系统提示词中的 `<available_skills>` 统一目录（覆盖 6 大来源）：
/// 本地 `local`、项目 `project`（未信任技能绝不注入 description，防提示词注入）、官方内置 `bundled`、
/// 已启用插件 `plugin`、已启用 MCP SEP-2640 远端技能 `mcp` 以及自动延迟暴露的 `builtin` / 外部工具。
pub fn build_prompt_available_skills_catalog(
    skills: &SkillStore,
    plugins: &PluginStore,
    mcp_runtime: &McpRuntimeManager,
    deferred_tools: &[DeferredToolInfo],
    workspace: Option<(&str, &Path)>,
    workspace_hooks: Option<&WorkspaceHooksManager>,
    enabled_mcp_ids: &HashSet<String>,
) -> String {
    let mut entries: Vec<String> = Vec::new();

    for s in skills.list().into_iter().filter(|s| s.has_skill_md) {
        let desc = s.description.trim();
        if desc.is_empty() {
            entries.push(format!("- skill://local/{}", s.name));
        } else {
            entries.push(format!("- skill://local/{}: {desc}", s.name));
        }
    }

    if let (Some((ws_id, ws_root)), Some(hooks)) = (workspace, workspace_hooks) {
        for item in hooks.inspect_project_skills(ws_id, ws_root) {
            if item.trusted {
                let desc = item.description.trim();
                if desc.is_empty() {
                    entries.push(format!("- skill://project/{}", item.name));
                } else {
                    entries.push(format!("- skill://project/{}: {desc}", item.name));
                }
            } else {
                entries.push(format!(
                    "- skill://project/{} {UNTRUSTED_PROJECT_SKILL_PROMPT_NOTE}",
                    item.name
                ));
            }
        }
    }

    for b in list_bundled_skills() {
        let desc = b.description.trim();
        if desc.is_empty() {
            entries.push(format!("- skill://bundled/{}", b.id));
        } else {
            entries.push(format!("- skill://bundled/{}: {desc}", b.id));
        }
    }

    for (plugin_id, skill_name, dir) in plugins.enabled_plugin_skill_dirs() {
        let Ok(skill_md) = resolve_safe_path(&dir, "SKILL.md") else {
            continue;
        };
        if !skill_md.is_file() {
            continue;
        }
        let raw = read_bounded_skill_text(&skill_md, MAX_SKILL_FRONTMATTER_BYTES, true)
            .unwrap_or_default();
        let (_parsed_name, desc) = parse_skill_frontmatter(&raw, &skill_name);
        let desc = desc.trim();
        if desc.is_empty() {
            entries.push(format!("- skill://plugin/{plugin_id}/{skill_name}"));
        } else {
            entries.push(format!("- skill://plugin/{plugin_id}/{skill_name}: {desc}"));
        }
    }

    let sanitize_prompt_field = |raw: &str| -> String {
        raw.replace(['\r', '\n'], " ")
            .replace("</available_skills>", "<\\/available_skills>")
            .trim()
            .to_string()
    };
    for (server_id, entry) in mcp_runtime.cached_skills_all() {
        if !enabled_mcp_ids.contains(normalize_mcp_server_id(&server_id)) {
            continue;
        }
        let raw_uri = entry.uri.trim();
        let fallback_uri = format!("skill://mcp/{server_id}/{}", entry.name);
        let uri = sanitize_prompt_field(if is_valid_mcp_skill_uri(&server_id, raw_uri) {
            raw_uri
        } else {
            &fallback_uri
        });
        let desc = sanitize_prompt_field(&entry.description);
        if desc.is_empty() {
            entries.push(format!("- {uri}"));
        } else {
            entries.push(format!("- {uri}: {desc}"));
        }
    }

    // 将自动延迟的已授权内置工具按组汇总为 `skill://builtin/<group>`，外部延迟工具按插件/MCP 分组
    let mut deferred_builtin: BTreeMap<String, Vec<String>> = BTreeMap::new();
    let mut deferred_external: BTreeMap<(String, String), Vec<String>> = BTreeMap::new();
    for item in deferred_tools {
        match item.source {
            ToolSourceKind::Local => {
                deferred_builtin
                    .entry(item.group_id.clone())
                    .or_default()
                    .push(item.name.clone());
            }
            ToolSourceKind::Plugin => {
                deferred_external
                    .entry(("plugin".to_string(), item.group_id.clone()))
                    .or_default()
                    .push(item.name.clone());
            }
            ToolSourceKind::Mcp => {
                deferred_external
                    .entry(("mcp".to_string(), item.group_id.clone()))
                    .or_default()
                    .push(item.name.clone());
            }
        }
    }
    for (group_id, mut names) in deferred_builtin {
        names.sort();
        names.dedup();
        let summary = builtin_group_summary(&group_id);
        entries.push(format!(
            "- skill://builtin/{group_id}: {summary}（已授权待展开 {} 件：{}；调用 skill_read(\"skill://builtin/{group_id}\") 或 tool_search 按需激活）",
            names.len(),
            names.join(", ")
        ));
    }
    for ((kind, group_id), mut names) in deferred_external {
        names.sort();
        names.dedup();
        entries.push(format!(
            "- deferred://{kind}/{group_id}: 已授权外部工具 {} 件（{}；调用 tool_search 按需激活）",
            names.len(),
            names.join(", ")
        ));
    }

    if entries.is_empty() {
        return String::new();
    }
    let mut lines = Vec::with_capacity(entries.len() + 2);
    lines.push("<available_skills>".to_string());
    lines.extend(entries);
    lines.push("</available_skills>".to_string());
    lines.join("\n")
}

/// 汇总 6 大来源的统一渐进式技能目录（供 `GET /api/v1/skills/catalog` 与 `skill_list` 共用）。
pub fn build_unified_skill_catalog(
    skills: &SkillStore,
    plugins: &PluginStore,
    mcp_runtime: &McpRuntimeManager,
    registry: Option<&ToolRegistry>,
    workspace: Option<(&str, &Path)>,
    workspace_hooks: Option<&WorkspaceHooksManager>,
    enabled_mcp_ids: &HashSet<String>,
) -> Vec<UnifiedSkillItemDto> {
    let mut out = Vec::new();

    // 1. 本地用户技能（`<data_dir>/skills/<name>/SKILL.md`）
    for s in skills.list().into_iter().filter(|s| s.has_skill_md) {
        out.push(UnifiedSkillItemDto {
            uri: format!("skill://local/{}", s.name),
            source: "local".to_string(),
            name: s.name,
            description: s.description,
            group_or_server: None,
            tool_names: Vec::new(),
        });
    }

    // 2. 项目工作区技能（`.agents/skills` / `skills` / `.mio/skills`，未信任技能隐藏描述与允许工具）
    if let (Some((ws_id, ws_root)), Some(hooks)) = (workspace, workspace_hooks) {
        for item in hooks.inspect_project_skills(ws_id, ws_root) {
            let (description, tool_names) = if item.trusted {
                (item.description, item.allowed_tools)
            } else {
                (UNTRUSTED_PROJECT_SKILL_CATALOG_DESC.to_string(), Vec::new())
            };
            out.push(UnifiedSkillItemDto {
                uri: format!("skill://project/{}", item.name),
                source: "project".to_string(),
                name: item.name,
                description,
                group_or_server: Some(item.dir_rel_path),
                tool_names,
            });
        }
    }

    // 3. 官方内置技能（`skill://bundled/<id>`）
    for b in list_bundled_skills() {
        out.push(UnifiedSkillItemDto {
            uri: format!("skill://bundled/{}", b.id),
            source: "bundled".to_string(),
            name: b.id,
            description: b.description,
            group_or_server: Some("bundled".to_string()),
            tool_names: Vec::new(),
        });
    }

    // 4. 已启用 Agent Plugin 1.0.0 内附技能（`<plugin>/skills/<name>/SKILL.md`）
    for (plugin_id, skill_name, dir) in plugins.enabled_plugin_skill_dirs() {
        let Ok(skill_md) = resolve_safe_path(&dir, "SKILL.md") else {
            continue;
        };
        if !skill_md.is_file() {
            continue;
        }
        let raw = read_bounded_skill_text(&skill_md, MAX_SKILL_FRONTMATTER_BYTES, true)
            .unwrap_or_default();
        let (_parsed_name, desc) = parse_skill_frontmatter(&raw, &skill_name);
        out.push(UnifiedSkillItemDto {
            uri: format!("skill://plugin/{plugin_id}/{skill_name}"),
            source: "plugin".to_string(),
            name: skill_name,
            description: desc,
            group_or_server: Some(plugin_id),
            tool_names: Vec::new(),
        });
    }

    // 5. 已启用 MCP 服务暴露的 SEP-2640 远端技能（屏蔽禁用/已删除服务的陈旧缓存与保留前缀伪造）
    for (server_id, entry) in mcp_runtime.cached_skills_all() {
        if !enabled_mcp_ids.contains(normalize_mcp_server_id(&server_id)) {
            continue;
        }
        let raw_uri = entry.uri.trim();
        let uri = if is_valid_mcp_skill_uri(&server_id, raw_uri) {
            raw_uri.to_string()
        } else {
            format!("skill://mcp/{server_id}/{}", entry.name)
        };
        out.push(UnifiedSkillItemDto {
            uri,
            source: "mcp".to_string(),
            name: entry.name,
            description: entry.description,
            group_or_server: Some(server_id),
            tool_names: Vec::new(),
        });
    }

    // 6. 内置工具组合成的渐进式技能（`skill://builtin/<group_id>`）
    if let Some(reg) = registry {
        let empty = std::collections::HashMap::new();
        let mut by_group: BTreeMap<String, Vec<String>> = BTreeMap::new();
        for dto in reg.catalog(&empty) {
            if dto.source != "LOCAL" || dto.group.trim().is_empty() {
                continue;
            }
            by_group.entry(dto.group).or_default().push(dto.name);
        }
        for (group_id, mut names) in by_group {
            names.sort();
            let summary = builtin_group_summary(&group_id);
            out.push(UnifiedSkillItemDto {
                uri: format!("skill://builtin/{group_id}"),
                source: "builtin".to_string(),
                name: group_id.clone(),
                description: format!("{summary}（含 {} 个内置工具）", names.len()),
                group_or_server: Some(group_id),
                tool_names: names,
            });
        }
    }

    out
}

pub(crate) fn sanitize_mcp_skill_rel_file(rel: &str) -> Result<String, String> {
    let trimmed = rel.trim();
    if trimmed.is_empty()
        || trimmed.starts_with('/')
        || trimmed.contains('\\')
        || trimmed.contains("://")
        || trimmed.contains('?')
        || trimmed.contains('#')
        || trimmed.contains('\0')
    {
        return Err(format!("安全拦截：非法 MCP 技能子文件路径 '{rel}'"));
    }
    let lower = trimmed.to_ascii_lowercase();
    if lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") {
        return Err(format!("安全拦截：MCP 技能子路径禁止编码穿越 '{rel}'"));
    }
    let mut parts = Vec::new();
    for seg in trimmed.split('/') {
        if seg.is_empty() || seg == "." || seg == ".." {
            return Err(format!("安全拦截：MCP 技能子路径包含越界片段 '{rel}'"));
        }
        parts.push(seg);
    }
    Ok(parts.join("/"))
}

pub(crate) fn read_bounded_skill_text(
    path: &std::path::Path,
    max_bytes: usize,
    truncate_ok: bool,
) -> Option<String> {
    let file = fs::File::open(path).ok()?;
    let mut buf = Vec::new();
    file.take((max_bytes as u64).saturating_add(1))
        .read_to_end(&mut buf)
        .ok()?;
    if buf.len() > max_bytes {
        if !truncate_ok {
            return None;
        }
        buf.truncate(max_bytes);
        if let Err(e) = std::str::from_utf8(&buf) {
            if e.error_len().is_none() {
                buf.truncate(e.valid_up_to());
            }
        }
    }
    Some(String::from_utf8_lossy(&buf).into_owned())
}

pub(crate) const RESERVED_NON_MCP_SKILL_PREFIXES: &[&str] = &[
    "skill://local/",
    "skill://project/",
    "skill://plugin/",
    "skill://bundled/",
    "skill://builtin/",
];

pub(crate) fn is_reserved_non_mcp_skill_uri(raw: &str) -> bool {
    RESERVED_NON_MCP_SKILL_PREFIXES
        .iter()
        .any(|prefix| raw.starts_with(prefix))
}

pub(crate) fn is_valid_mcp_skill_uri(server_id: &str, raw_uri: &str) -> bool {
    raw_uri.starts_with("skill://")
        && !is_reserved_non_mcp_skill_uri(raw_uri)
        && (!raw_uri.starts_with("skill://mcp/")
            || raw_uri.starts_with(&format!("skill://mcp/{server_id}/")))
}

pub(crate) fn format_builtin_group_playbook(
    group_id: &str,
    matched: &[mio_model::ToolDefinitionDto],
    tool_names: &[String],
) -> String {
    let mut lines = vec![
        format!("# 内置能力技能：skill://builtin/{group_id}"),
        String::new(),
        builtin_group_summary(group_id).to_string(),
        String::new(),
        "## 已为本会话激活的工具清单".to_string(),
    ];
    for dto in matched {
        let req = dto
            .input_schema
            .get("required")
            .and_then(serde_json::Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(serde_json::Value::as_str)
                    .collect::<Vec<_>>()
                    .join(", ")
            })
            .unwrap_or_default();
        let req_note = if req.is_empty() {
            String::new()
        } else {
            format!(" [必填: {req}]")
        };
        lines.push(format!("- `{}`{req_note}：{}", dto.name, dto.description));
    }
    lines.push(String::new());
    lines.push(format!(
        "已揭示 {} 个工具（{}）；所有工具调用均遵守当前会话权限与 OS 沙箱围栏。",
        tool_names.len(),
        tool_names.join(", ")
    ));
    lines.join("\n")
}
