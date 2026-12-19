//! 统一渐进式技能目录（4 合 1：`builtin` 内置 25 组 + `local` 本地/项目 + `plugin` Agent Plugin 1.0.0 + `mcp` SEP-2640 远端技能）：
//! - `skill_list`：按来源筛选/分页列出所有技能的极简索引（省 Token）；
//! - `skill`：按 `skill://...` URI 或短别名按需加载完整 `SKILL.md` / 内置工具组 Playbook / 附属子文件，
//!   并在加载后自动为当前会话揭示对应工具（`ToolRevealRegistry`）；远端 MCP 技能强制走 SHA-256 完整性校验。

use crate::effective_config::EffectiveSessionConfig;
use crate::mcp_runtime::McpRuntimeManager;
use crate::workspace_hooks::WorkspaceHooksManager;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode, UnifiedSkillItemDto};
use mio_plugin::PluginStore;
use mio_tools::{
    builtin_group_summary, parse_allowed_tools, parse_skill_frontmatter, resolve_safe_path,
    DeferredToolInfo, SkillStore, Tool, ToolAccessPolicy, ToolCallContext, ToolRegistry,
    ToolResult, ToolRevealRegistry, ToolSourceKind,
};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::fs;
use std::sync::{Arc, OnceLock, Weak};

/// 拼装 Batch-1 系统提示词中的 `<available_skills>` 统一目录：
/// 同时呈现本地技能（`skill://local/...`）、已启用插件技能（`skill://plugin/...`）、
/// 已连接 MCP SEP-2640 远端技能（`skill://mcp/...`）以及因自动延迟暴露折叠的已授权工具组（`skill://builtin/<group>` / 外部延迟工具）。
pub fn build_prompt_available_skills_catalog(
    skills: &SkillStore,
    plugins: &PluginStore,
    mcp_runtime: &McpRuntimeManager,
    deferred_tools: &[DeferredToolInfo],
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

    for (server_id, entry) in mcp_runtime.cached_skills_all() {
        let uri = if entry.uri.starts_with("skill://") {
            entry.uri.clone()
        } else {
            format!("skill://mcp/{server_id}/{}", entry.name)
        };
        let desc = entry.description.trim();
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
            "- skill://builtin/{group_id}: {summary}（已授权待展开 {} 件：{}；调用 skill(\"skill://builtin/{group_id}\") 或 search_tools 按需激活）",
            names.len(),
            names.join(", ")
        ));
    }
    for ((kind, group_id), mut names) in deferred_external {
        names.sort();
        names.dedup();
        entries.push(format!(
            "- deferred://{kind}/{group_id}: 已授权外部工具 {} 件（{}；调用 search_tools 按需激活）",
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

/// 汇总 4 大来源的统一渐进式技能目录（供 `GET /api/v1/skills/catalog` 与 `skill_list` 共用）。
pub fn build_unified_skill_catalog(
    skills: &SkillStore,
    plugins: &PluginStore,
    mcp_runtime: &McpRuntimeManager,
    registry: Option<&ToolRegistry>,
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

    // 2. 已启用 Agent Plugin 1.0.0 内附技能（`<plugin>/skills/<name>/SKILL.md`）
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

    // 3. 已连接 MCP 服务暴露的 SEP-2640 远端技能
    for (server_id, entry) in mcp_runtime.cached_skills_all() {
        let uri = if entry.uri.starts_with("skill://") {
            entry.uri.clone()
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

    // 4. 内置 25 组工具合成的渐进式技能（`skill://builtin/<group_id>`）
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

#[allow(clippy::too_many_arguments)]
pub fn register_unified_skill_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    skills: Arc<SkillStore>,
    plugins: Arc<PluginStore>,
    mcp_runtime: McpRuntimeManager,
    reveal: ToolRevealRegistry,
    workspace_hooks: WorkspaceHooksManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
) {
    registry.register(Arc::new(UnifiedSkillListTool {
        skills: skills.clone(),
        plugins: plugins.clone(),
        mcp_runtime: mcp_runtime.clone(),
        reg_weak: reg_weak.clone(),
    }));
    registry.register(Arc::new(UnifiedSkillTool {
        db,
        skills,
        plugins,
        mcp_runtime,
        reveal,
        workspace_hooks,
        reg_weak,
    }));
}

struct UnifiedSkillListTool {
    skills: Arc<SkillStore>,
    plugins: Arc<PluginStore>,
    mcp_runtime: McpRuntimeManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
}

#[async_trait]
impl Tool for UnifiedSkillListTool {
    fn name(&self) -> &str {
        "skill_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "统一分页列出所有可用技能（本地 local / 插件 plugin / 远端 SEP-2640 MCP / 内置工具组 builtin），每页默认 16 项。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "source": {
                        "type": "string",
                        "enum": ["all", "local", "plugin", "mcp", "builtin"],
                        "description": "可选来源筛选，默认 all"
                    },
                    "offset": {
                        "type": "integer",
                        "minimum": 0,
                        "description": "跳过的技能数量，默认 0"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let source_filter = args
            .get("source")
            .and_then(Value::as_str)
            .map(str::trim)
            .map(str::to_ascii_lowercase)
            .unwrap_or_else(|| "all".to_string());
        let reg = self.reg_weak.get().and_then(Weak::upgrade);
        let mut all = build_unified_skill_catalog(
            &self.skills,
            &self.plugins,
            &self.mcp_runtime,
            reg.as_deref(),
        );
        if source_filter != "all" {
            all.retain(|item| item.source == source_filter);
        }
        if all.is_empty() {
            return ToolResult::ok("当前筛选条件下没有可用技能。");
        }
        let offset = args
            .get("offset")
            .and_then(Value::as_u64)
            .map(|v| v as usize)
            .unwrap_or(0)
            .min(all.len());
        let page: Vec<_> = all.iter().skip(offset).take(16).collect();
        let next = offset + page.len();
        let lines: Vec<String> = page
            .iter()
            .map(|s| {
                let desc = s.description.trim();
                if desc.is_empty() {
                    format!("- {} ({})", s.uri, s.source)
                } else {
                    format!("- {} — {desc}", s.uri)
                }
            })
            .collect();
        let suffix = if next < all.len() {
            format!("\n可用 offset={next} 继续查看。")
        } else {
            String::new()
        };
        ToolResult::ok(format!(
            "可用技能共 {} 个（source={source_filter}），本页 {} 个：\n{}{}",
            all.len(),
            page.len(),
            lines.join("\n"),
            suffix
        ))
    }
}

struct UnifiedSkillTool {
    db: MioDb,
    skills: Arc<SkillStore>,
    plugins: Arc<PluginStore>,
    mcp_runtime: McpRuntimeManager,
    reveal: ToolRevealRegistry,
    workspace_hooks: WorkspaceHooksManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
}

#[async_trait]
impl Tool for UnifiedSkillTool {
    fn name(&self) -> &str {
        "skill"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按标准 skill:// URI 或简称加载技能说明全文（覆盖内置工具组 builtin、本地/项目技能、Agent Plugin 技能与远端 SEP-2640 MCP 技能），并自动揭示该技能允许或包含的工具。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": {
                        "type": "string",
                        "description": "技能 URI 或标识：skill://builtin/<组>、skill://local/<名>、skill://plugin/<插件>/<名>、skill://mcp/<服务>/<名>、project:<路径> 或简称"
                    },
                    "file": {
                        "type": "string",
                        "description": "可选：读取技能目录内的附属参考文件（默认 SKILL.md）"
                    }
                },
                "required": ["name"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw_name) = args
            .get("name")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 name。");
        };
        let rel_file = args
            .get("file")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or("SKILL.md");

        // 1. 内置工具组渐进式技能：`skill://builtin/<group>` / `builtin:<group>` / `builtin/<group>`
        if let Some(group_id) = raw_name
            .strip_prefix("skill://builtin/")
            .or_else(|| raw_name.strip_prefix("builtin:"))
            .or_else(|| raw_name.strip_prefix("builtin/"))
        {
            return self.load_builtin_group_skill(group_id.trim(), ctx).await;
        }

        // 2. 远端 SEP-2640 MCP 技能（`skill://mcp/<sid>/<name>` 或匹配已缓存的远端 `skill://...` URI）
        if let Some(res) = self.try_load_mcp_skill(raw_name, rel_file, ctx).await {
            return res;
        }

        // 3. 已启用 Agent Plugin 1.0.0 内附技能：`skill://plugin/<pid>/<name>` 或 `plugin:<pid>/<name>`
        if let Some(rest) = raw_name
            .strip_prefix("skill://plugin/")
            .or_else(|| raw_name.strip_prefix("plugin:"))
        {
            return self.load_plugin_skill(rest, rel_file, ctx).await;
        }

        // 4. 项目工作区技能（仅限 `.agents/skills/` 或 `skills/`，严禁任意工作区路径，并过 SHA-256 零信任门）
        if !raw_name.starts_with("global:") && !raw_name.starts_with("skill://local/") {
            let rel = raw_name
                .strip_prefix("project:")
                .or_else(|| raw_name.strip_prefix("skill://project/"))
                .unwrap_or(raw_name)
                .trim();
            let candidate_bases = [
                resolve_safe_path(&ctx.workspace_root, &format!(".agents/skills/{rel}")),
                resolve_safe_path(&ctx.workspace_root, &format!("skills/{rel}")),
            ];
            for base in candidate_bases.into_iter().flatten() {
                if let Ok(path) = resolve_safe_path(&base, rel_file) {
                    if path.is_file() {
                        if let Some(text) = read_bounded_skill_text(&path, MAX_SKILL_FULL_BYTES, false) {
                            let loc = path
                                .strip_prefix(&ctx.workspace_root)
                                .ok()
                                .map(|p| p.to_string_lossy().replace('\\', "/"))
                                .unwrap_or_else(|| format!("{rel}/{rel_file}"));
                            let ws_key = ctx
                                .workspace_id
                                .as_deref()
                                .filter(|s| !s.trim().is_empty())
                                .map(str::to_string)
                                .unwrap_or_else(|| ctx.workspace_root.to_string_lossy().to_string());
                            let (trusted, sha) = self.workspace_hooks.is_project_skill_trusted(
                                &ws_key,
                                &loc,
                                text.as_bytes(),
                            );
                            if !trusted {
                                return ToolResult::err(format!(
                                    "安全拦截（零信任门）：项目级技能 '{loc}'（SHA-256: {}）尚未获得工作区信任或内容已变更，已拒绝加载与揭示工具。",
                                    &sha[..12.min(sha.len())]
                                ));
                            }
                            let note = self.reveal_allowed_tools(&text, ctx, None).await;
                            let dir_loc = base
                                .strip_prefix(&ctx.workspace_root)
                                .ok()
                                .map(|p| p.to_string_lossy().replace('\\', "/"))
                                .unwrap_or_else(|| rel.to_string());
                            return ToolResult::ok(format!(
                                "已加载项目技能「{raw_name}」（{rel_file}）：\n\n{text}\n\n附属目录：{dir_loc}/{note}"
                            ));
                        }
                    }
                }
            }
            if raw_name.starts_with("project:") || raw_name.starts_with("skill://project/") {
                return ToolResult::err(format!("项目技能不可用：{raw_name}"));
            }
        }

        // 5. 本地全局技能（`<data_dir>/skills/<name>/`）
        let local_name = raw_name
            .strip_prefix("skill://local/")
            .or_else(|| raw_name.strip_prefix("global:"))
            .unwrap_or(raw_name);
        if let Some(text) = self.skills.read_text(local_name, rel_file) {
            let note = self.reveal_allowed_tools(&text, ctx, None).await;
            return ToolResult::ok(format!(
                "已加载本地技能「skill://local/{local_name}」（{rel_file}）：\n\n{text}\n\n附属目录：skills/{local_name}/{note}"
            ));
        }

        // 6. 简称兜底：尝试按技能名匹配已启用插件技能
        for (pid, sname, sdir) in self.plugins.enabled_plugin_skill_dirs() {
            if sname == raw_name {
                if let Ok(target) = resolve_safe_path(&sdir, rel_file) {
                    if let Some(text) = read_bounded_skill_text(&target, MAX_SKILL_FULL_BYTES, false) {
                        let note = self.reveal_allowed_tools(&text, ctx, Some(&pid)).await;
                        return ToolResult::ok(format!(
                            "已加载插件技能「skill://plugin/{pid}/{sname}」（{rel_file}）：\n\n{text}{note}"
                        ));
                    }
                }
            }
        }

        ToolResult::err(format!("❌ 未找到可加载的技能「{raw_name}」。"))
    }
}

impl UnifiedSkillTool {
    async fn load_builtin_group_skill(&self, group_id: &str, ctx: &ToolCallContext) -> ToolResult {
        let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) else {
            return ToolResult::err("内置工具注册表尚未就绪。");
        };
        let empty = std::collections::HashMap::new();
        let group_tools: Vec<_> = reg
            .catalog(&empty)
            .into_iter()
            .filter(|d| d.source == "LOCAL" && d.group.eq_ignore_ascii_case(group_id))
            .collect();
        if group_tools.is_empty() {
            return ToolResult::err(format!("未找到内置工具组技能：skill://builtin/{group_id}"));
        }
        // 严格遵守会话 localTools 准入策略（Fail-Closed）：未在当前会话启用的内置工具组绝不可经 skill://builtin/<group> 越权揭示
        let policy = self.load_session_access_policy(&ctx.session_id).await;
        let matched: Vec<_> = group_tools
            .into_iter()
            .filter(|d| policy.is_authorized(ToolSourceKind::Local, &d.group, &d.name))
            .collect();
        if matched.is_empty() {
            return ToolResult::err(format!(
                "安全拦截：内置工具组 '{group_id}' 未在当前会话启用，无法通过 skill://builtin/{group_id} 加载或揭示。"
            ));
        }
        let tool_names: Vec<String> = matched.iter().map(|d| d.name.clone()).collect();
        if !ctx.session_id.trim().is_empty() {
            self.reveal.reveal(&ctx.session_id, &tool_names);
        }
        let mut lines = vec![
            format!("# 内置能力技能：skill://builtin/{group_id}"),
            String::new(),
            builtin_group_summary(group_id).to_string(),
            String::new(),
            "## 已为本会话激活的工具清单".to_string(),
        ];
        for dto in &matched {
            let req = dto
                .input_schema
                .get("required")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(Value::as_str)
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
        ToolResult::ok(lines.join("\n"))
    }

    async fn load_plugin_skill(&self, rest: &str, rel_file: &str, ctx: &ToolCallContext) -> ToolResult {
        let mut parts = rest.splitn(2, '/');
        let pid = parts.next().unwrap_or("").trim();
        let sname = parts.next().unwrap_or("").trim();
        for (p, s, dir) in self.plugins.enabled_plugin_skill_dirs() {
            if p == pid && (sname.is_empty() || s == sname) {
                let Ok(target) = resolve_safe_path(&dir, rel_file) else {
                    return ToolResult::err(format!("非法附属文件路径：{rel_file}"));
                };
                if let Some(text) = read_bounded_skill_text(&target, MAX_SKILL_FULL_BYTES, false) {
                    let note = self.reveal_allowed_tools(&text, ctx, Some(&p)).await;
                    return ToolResult::ok(format!(
                        "已加载插件技能「skill://plugin/{p}/{s}」（{rel_file}）：\n\n{text}{note}"
                    ));
                }
            }
        }
        ToolResult::err(format!("❌ 未找到插件技能：skill://plugin/{rest}"))
    }

    async fn try_load_mcp_skill(
        &self,
        raw_name: &str,
        rel_file: &str,
        ctx: &ToolCallContext,
    ) -> Option<ToolResult> {
        let cached = self.mcp_runtime.cached_skills_all();
        let found = cached.into_iter().find(|(sid, entry)| {
            entry.uri == raw_name
                || format!("skill://mcp/{sid}/{}", entry.name) == raw_name
                || format!("mcp:{sid}/{}", entry.name) == raw_name
                || (raw_name.starts_with("skill://") && entry.uri == raw_name)
        })?;

        let safe_rel = match sanitize_mcp_skill_rel_file(rel_file) {
            Ok(v) => v,
            Err(err) => return Some(ToolResult::err(err)),
        };

        let (server_id, entry) = found;
        let server = match crate::runner::resolve_enabled_mcp_server(
            &self.db,
            &self.plugins,
            &server_id,
        )
        .await
        {
            Ok(s) => s,
            Err(err) => return Some(ToolResult::err(err)),
        };

        let expected_sha = entry
            .files
            .iter()
            .find(|f| f.path.eq_ignore_ascii_case(&safe_rel))
            .and_then(|f| f.sha256.clone());

        let base_uri = entry.uri.trim_end_matches('/');
        let target_uri = if base_uri.ends_with(&format!("/{safe_rel}")) {
            base_uri.to_string()
        } else {
            format!("{base_uri}/{safe_rel}")
        };

        match self
            .mcp_runtime
            .read_skill_file_verified(&server, &target_uri, expected_sha.as_deref())
            .await
        {
            Ok(file) => {
                let note = self.reveal_allowed_tools(&file.text, ctx, Some(&server_id)).await;
                let manifest_files: Vec<String> = entry
                    .files
                    .iter()
                    .map(|f| f.path.clone())
                    .collect();
                let files_note = if manifest_files.is_empty() {
                    String::new()
                } else {
                    format!("\n\n技能附属文件清单：{}", manifest_files.join(", "))
                };
                let short_sha = file.sha256.get(..12).unwrap_or(&file.sha256);
                let verify_badge = if file.verified {
                    format!("SHA-256 已校验通过 ({short_sha})")
                } else {
                    format!("SHA-256={short_sha}")
                };
                Some(ToolResult::ok(format!(
                    "已加载远端 MCP 技能「{}」（{safe_rel} · {verify_badge}）：\n\n{}{}{}",
                    entry.uri, file.text, files_note, note
                )))
            }
            Err(err) => Some(ToolResult::err(format!("❌ 加载远端 MCP 技能失败：{err}"))),
        }
    }

    async fn reveal_allowed_tools(
        &self,
        skill_text: &str,
        ctx: &ToolCallContext,
        owner_group: Option<&str>,
    ) -> String {
        let declared = parse_allowed_tools(skill_text);
        if declared.is_empty() {
            return String::new();
        }
        let wanted: Vec<String> = declared
            .iter()
            .map(|s| s.split('(').next().unwrap_or(s).trim().to_ascii_lowercase())
            .filter(|s| !s.is_empty())
            .collect();
        // 严格经单一 ToolAccessPolicy 判定准入交集（统一支持大小写不敏感组/工具名、插件 `"plugins"` 总开关与 owner_group，
        // 绝不允许任意 SKILL.md 越权解锁会话未启用的本地内置高危工具组）。
        let policy = self.load_session_access_policy(&ctx.session_id).await;
        let mut pool: Vec<(String, String, ToolSourceKind)> = Vec::new();
        if let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) {
            for (name, meta) in reg.catalog_metas() {
                pool.push((
                    name,
                    meta.group_id,
                    ToolSourceKind::from_catalog_source(&meta.source),
                ));
            }
        }
        for dto in self.mcp_runtime.snapshot().cached_tools {
            pool.push((dto.name, dto.group, ToolSourceKind::Mcp));
        }
        for dto in crate::plugin_bridge::plugin_tool_catalog(&self.plugins) {
            pool.push((dto.name, dto.group, ToolSourceKind::Plugin));
        }
        let matched: Vec<String> = pool
            .into_iter()
            .filter(|(name, group, source)| {
                wanted.iter().any(|w| w == &name.to_ascii_lowercase())
                    && policy.is_permitted_for_skill_reveal(*source, group, name, owner_group)
            })
            .map(|(name, _, _)| name)
            .collect();
        if !matched.is_empty() && !ctx.session_id.trim().is_empty() {
            self.reveal.reveal(&ctx.session_id, &matched);
            format!(
                "\n\n声明允许工具：{}（已为本会话揭示已授权子集：{}；仍遵守既有审批与权限规则）",
                declared.join(", "),
                matched.join(", ")
            )
        } else {
            format!(
                "\n\n声明允许工具：{}（供参考，受本会话工具准入与审批规则约束）",
                declared.join(", ")
            )
        }
    }

    async fn load_session_access_policy(&self, session_id: &str) -> ToolAccessPolicy {
        let sid = session_id.trim();
        if sid.is_empty() {
            return ToolAccessPolicy::from_optional_fail_closed(None, Vec::new());
        }
        let local_tools = EffectiveSessionConfig::load(&self.db, sid)
            .await
            .ok()
            .map(|cfg| cfg.local_tools());
        ToolAccessPolicy::from_optional_fail_closed(local_tools, Vec::new())
    }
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

const MAX_SKILL_FRONTMATTER_BYTES: usize = 64 * 1024;
const MAX_SKILL_FULL_BYTES: usize = 2 * 1024 * 1024;

fn read_bounded_skill_text(path: &std::path::Path, max_bytes: usize, truncate_ok: bool) -> Option<String> {
    use std::io::Read;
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
