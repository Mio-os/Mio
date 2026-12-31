//! 统一渐进式技能目录（6 合 1：`local` 本地 / `project` 项目 / `bundled` 官方内置 / `plugin` Agent Plugin 1.0.0 / `mcp` SEP-2640 远端技能 / `builtin` 内置工具组）：
//! - `skill_list`：按来源筛选/分页列出所有技能的极简索引（省 Token）；
//! - `skill_read`：按 `skill://...` URI 或短别名按需加载完整 `SKILL.md` / 内置工具组 Playbook / 附属子文件，
//!   并在加载后自动为当前会话揭示对应工具（`ToolRevealRegistry`）；项目技能走整包 SHA-256 零信任门，远端 MCP 技能强制走 SHA-256 完整性校验。

use crate::effective_config::EffectiveSessionConfig;
use crate::mcp_runtime::McpRuntimeManager;
use crate::node_stores::read_bundled_skill;
use crate::project_skill_trust::{ensure_no_symlink_components, resolve_workspace_trust_key};
use crate::runner::{enabled_mcp_server_allowlist, normalize_mcp_server_id};
pub use crate::unified_skills_catalog::{
    build_prompt_available_skills_catalog, build_unified_skill_catalog,
};
use crate::unified_skills_catalog::{
    format_builtin_group_playbook, is_reserved_non_mcp_skill_uri, read_bounded_skill_text,
    sanitize_mcp_skill_rel_file, MAX_SKILL_FULL_BYTES,
};
use crate::workspace_hooks::{sha256_hex, WorkspaceHooksManager};
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use mio_plugin::PluginStore;
use mio_tools::{
    has_internal_skill_temp_segment, list_skill_auxiliary_files, parse_allowed_tools,
    resolve_safe_path, skill_file_sha256, SkillStore, Tool, ToolAccessPolicy, ToolCallContext,
    ToolRegistry, ToolResult, ToolRevealRegistry, ToolSourceKind, WorkspaceStore,
    PROJECT_SKILL_SUBDIRS,
};
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::{Arc, OnceLock, Weak};

const MAX_AUX_LIST_ENTRIES: usize = 64;

#[allow(clippy::too_many_arguments)]
pub fn register_unified_skill_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    workspaces: Arc<WorkspaceStore>,
    skills: Arc<SkillStore>,
    plugins: Arc<PluginStore>,
    mcp_runtime: McpRuntimeManager,
    reveal: ToolRevealRegistry,
    workspace_hooks: WorkspaceHooksManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
) {
    registry.register(Arc::new(UnifiedSkillListTool {
        db: db.clone(),
        workspaces: workspaces.clone(),
        skills: skills.clone(),
        plugins: plugins.clone(),
        mcp_runtime: mcp_runtime.clone(),
        workspace_hooks: workspace_hooks.clone(),
        reg_weak: reg_weak.clone(),
    }));
    registry.register(Arc::new(UnifiedSkillTool {
        db,
        workspaces,
        skills,
        plugins,
        mcp_runtime,
        reveal,
        workspace_hooks,
        reg_weak,
    }));
}

fn resolve_ws_key(workspaces: &WorkspaceStore, ctx: &ToolCallContext) -> String {
    resolve_workspace_trust_key(
        Some(workspaces),
        ctx.workspace_id.as_deref(),
        ctx.container_id.as_deref(),
        &ctx.workspace_root,
    )
}

fn format_aux_files_note(raw_name: &str, skill_dir: &Path) -> String {
    let aux = list_skill_auxiliary_files(skill_dir, MAX_AUX_LIST_ENTRIES);
    if aux.is_empty() {
        "\n\n附属文件：无".to_string()
    } else {
        format!(
            "\n\n附属文件（请调用 skill_read(name=\"{raw_name}\", file=\"<路径>\") 读取）：{}",
            aux.join(", ")
        )
    }
}

struct UnifiedSkillListTool {
    db: MioDb,
    workspaces: Arc<WorkspaceStore>,
    skills: Arc<SkillStore>,
    plugins: Arc<PluginStore>,
    mcp_runtime: McpRuntimeManager,
    workspace_hooks: WorkspaceHooksManager,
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
            description: "统一分页列出所有可用技能（local / project / bundled / plugin / mcp / builtin），每页默认 16 项。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "source": {
                        "type": "string",
                        "enum": ["all", "local", "project", "bundled", "plugin", "mcp", "builtin"],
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

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let source_filter = args
            .get("source")
            .and_then(Value::as_str)
            .map(str::trim)
            .map(str::to_ascii_lowercase)
            .unwrap_or_else(|| "all".to_string());
        let reg = self.reg_weak.get().and_then(Weak::upgrade);
        let db = self.db.clone();
        let workspaces = Arc::clone(&self.workspaces);
        let skills = Arc::clone(&self.skills);
        let plugins = Arc::clone(&self.plugins);
        let mcp_runtime = self.mcp_runtime.clone();
        let hooks = self.workspace_hooks.clone();
        let ctx_ws_id = ctx.workspace_id.clone();
        let ctx_container_id = ctx.container_id.clone();
        let ws_root = ctx.workspace_root.clone();
        let mut all = tokio::task::spawn_blocking(move || {
            let ws_key = resolve_workspace_trust_key(
                Some(&workspaces),
                ctx_ws_id.as_deref(),
                ctx_container_id.as_deref(),
                &ws_root,
            );
            let enabled_mcp_ids = enabled_mcp_server_allowlist(
                db.list_mcp_servers(),
                plugins.enabled_plugin_mcp_servers(),
            );
            build_unified_skill_catalog(
                &skills,
                &plugins,
                &mcp_runtime,
                reg.as_deref(),
                Some((&ws_key, &ws_root)),
                Some(&hooks),
                &enabled_mcp_ids,
            )
        })
        .await
        .unwrap_or_default();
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
    workspaces: Arc<WorkspaceStore>,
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
        "skill_read"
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
            description: "按标准 skill:// URI 或简称加载技能说明全文（覆盖 local / project / bundled / plugin / mcp / builtin），并自动揭示该技能允许或包含的工具。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": {
                        "type": "string",
                        "description": "技能 URI 或标识：skill://builtin/<组>、skill://bundled/<id>、skill://project/<名>、skill://local/<名>、skill://plugin/<插件>/<名>、skill://mcp/<服务>/<名>、project:<路径> 或简称"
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
        if has_internal_skill_temp_segment(rel_file) {
            return ToolResult::err("安全拦截：禁止读取技能内部临时文件（.mio_skill_*.tmp）。");
        }

        // 1. 内置工具组渐进式技能：`skill://builtin/<group>` / `builtin:<group>` / `builtin/<group>`
        if let Some(group_id) = raw_name
            .strip_prefix("skill://builtin/")
            .or_else(|| raw_name.strip_prefix("builtin:"))
            .or_else(|| raw_name.strip_prefix("builtin/"))
        {
            return self.load_builtin_group_skill(group_id.trim(), ctx).await;
        }

        // 2. 官方内置技能（显式前缀）：`skill://bundled/<id>` / `bundled:<id>` / `bundled/<id>`
        if let Some(bundled_id) = raw_name
            .strip_prefix("skill://bundled/")
            .or_else(|| raw_name.strip_prefix("bundled:"))
            .or_else(|| raw_name.strip_prefix("bundled/"))
        {
            return self.load_bundled_skill(bundled_id.trim(), rel_file, ctx).await;
        }

        // 3. 远端 SEP-2640 MCP 技能（`skill://mcp/<sid>/<name>` 或匹配已缓存的远端 `skill://...` URI）
        if let Some(res) = self.try_load_mcp_skill(raw_name, rel_file, ctx, false).await {
            return res;
        }

        // 4. 已启用 Agent Plugin 1.0.0 内附技能：`skill://plugin/<pid>/<name>` 或 `plugin:<pid>/<name>`
        if let Some(rest) = raw_name
            .strip_prefix("skill://plugin/")
            .or_else(|| raw_name.strip_prefix("plugin:"))
        {
            return self.load_plugin_skill(rest, rel_file, ctx).await;
        }

        // 5. 项目工作区技能（`.agents/skills/`、`skills/`、`.mio/skills/`，过整包 SHA-256 零信任门）
        if !raw_name.starts_with("global:") && !raw_name.starts_with("skill://local/") {
            let rel = raw_name
                .strip_prefix("project:")
                .or_else(|| raw_name.strip_prefix("skill://project/"))
                .unwrap_or(raw_name)
                .trim();
            if let Some(res) = self.try_load_project_skill(raw_name, rel, rel_file, ctx).await {
                return res;
            }
            if raw_name.starts_with("project:") || raw_name.starts_with("skill://project/") {
                return ToolResult::err(format!("项目技能不可用：{raw_name}"));
            }
        }

        // 6. 本地全局技能（`<data_dir>/skills/<name>/`）
        let local_name = raw_name
            .strip_prefix("skill://local/")
            .or_else(|| raw_name.strip_prefix("global:"))
            .unwrap_or(raw_name);
        if let Some(text) = self.skills.read_text(local_name, rel_file) {
            let (sha_badge, aux_note) = match resolve_safe_path(self.skills.root(), local_name) {
                Ok(local_dir) => {
                    let sha = resolve_safe_path(&local_dir, rel_file)
                        .ok()
                        .and_then(|p| skill_file_sha256(&p))
                        .unwrap_or_else(|| sha256_hex(text.as_bytes()));
                    (sha, format_aux_files_note(raw_name, &local_dir))
                }
                Err(_) => (sha256_hex(text.as_bytes()), "\n\n附属文件：无".to_string()),
            };
            let note = if rel_file.eq_ignore_ascii_case("SKILL.md") {
                self.reveal_allowed_tools(&text, ctx, None).await
            } else {
                String::new()
            };
            return ToolResult::ok(format!(
                "已加载本地技能「skill://local/{local_name}」（{rel_file} · sha256={sha_badge}）：\n\n{text}{aux_note}{note}"
            ));
        }
        if raw_name.starts_with("skill://local/") || raw_name.starts_with("global:") {
            return ToolResult::err(format!("本地技能不可用：{raw_name}"));
        }

        // 7. 简称兜底顺序（项目 -> 本地已在上方执行）：bundled -> plugin -> 已启用 MCP
        if rel_file.eq_ignore_ascii_case("SKILL.md") {
            if let Some(text) = read_bundled_skill(raw_name) {
                let note = self.reveal_allowed_tools(&text, ctx, None).await;
                return ToolResult::ok(format!(
                    "已加载内置技能「skill://bundled/{raw_name}」（SKILL.md）：\n\n{text}{note}"
                ));
            }
        }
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
        if let Some(res) = self.try_load_mcp_skill(raw_name, rel_file, ctx, true).await {
            return res;
        }

        ToolResult::err(format!("❌ 未找到可加载的技能「{raw_name}」。"))
    }
}

impl UnifiedSkillTool {
    async fn load_bundled_skill(
        &self,
        id: &str,
        rel_file: &str,
        ctx: &ToolCallContext,
    ) -> ToolResult {
        if !rel_file.eq_ignore_ascii_case("SKILL.md") {
            return ToolResult::err(format!("内置技能「skill://bundled/{id}」仅包含 SKILL.md，无附属文件：{rel_file}"));
        }
        let Some(text) = read_bundled_skill(id) else {
            return ToolResult::err(format!("未找到内置技能：skill://bundled/{id}"));
        };
        let note = self.reveal_allowed_tools(&text, ctx, None).await;
        ToolResult::ok(format!(
            "已加载内置技能「skill://bundled/{id}」（SKILL.md）：\n\n{text}{note}"
        ))
    }

    async fn try_load_project_skill(
        &self,
        raw_name: &str,
        rel: &str,
        rel_file: &str,
        ctx: &ToolCallContext,
    ) -> Option<ToolResult> {
        if has_internal_skill_temp_segment(rel) || has_internal_skill_temp_segment(rel_file) {
            return Some(ToolResult::err(
                "安全拦截（零信任门）：禁止读取技能内部临时文件（.mio_skill_*.tmp）。",
            ));
        }
        let canon_root = std::fs::canonicalize(&ctx.workspace_root).ok()?;
        let ws_key = resolve_ws_key(&self.workspaces, ctx);
        let is_explicit_project =
            raw_name.starts_with("project:") || raw_name.starts_with("skill://project/");
        let norm_rel = rel.trim_start_matches('/');
        let stripped_rel = PROJECT_SKILL_SUBDIRS
            .iter()
            .find_map(|sub| norm_rel.strip_prefix(&format!("{sub}/")))
            .unwrap_or(norm_rel);
        if stripped_rel.is_empty() || stripped_rel.contains('/') || stripped_rel.starts_with('.') {
            return is_explicit_project.then(|| {
                ToolResult::err("安全拦截（零信任门）：非法项目技能名称或隐藏目录路径。")
            });
        }
        for subdir in PROJECT_SKILL_SUBDIRS {
            if let Err(err) = ensure_no_symlink_components(&ctx.workspace_root, subdir) {
                if is_explicit_project {
                    return Some(ToolResult::err(format!("安全拦截（零信任门）：{err}")));
                }
                continue;
            }
            let joined = format!("{subdir}/{stripped_rel}");
            let base = match ensure_no_symlink_components(&ctx.workspace_root, &joined) {
                Ok(p) => p,
                Err(err) => {
                    return Some(ToolResult::err(format!("安全拦截（零信任门）：{err}")));
                }
            };
            if !base.is_dir() {
                continue;
            }
            let Ok(canon_base) = std::fs::canonicalize(&base) else {
                continue;
            };
            if !mio_model::path_starts_with_os(&canon_base, &canon_root) {
                continue;
            }
            let Ok(path) = ensure_no_symlink_components(&canon_base, rel_file) else {
                return Some(ToolResult::err(format!(
                    "安全拦截（零信任门）：附属文件 '{rel_file}' 存在非法路径或符号链接。"
                )));
            };
            if !path.is_file() {
                continue;
            }
            let Ok(canon_path) = std::fs::canonicalize(&path) else {
                continue;
            };
            if !mio_model::path_starts_with_os(&canon_path, &canon_base) {
                continue;
            }
            let dir_loc = canon_base
                .strip_prefix(&canon_root)
                .ok()
                .map(|p| p.to_string_lossy().replace('\\', "/"))
                .unwrap_or_else(|| joined.replace('\\', "/"));
            let loc = canon_path
                .strip_prefix(&canon_root)
                .ok()
                .map(|p| p.to_string_lossy().replace('\\', "/"))
                .unwrap_or_else(|| format!("{dir_loc}/{rel_file}"));
            // 先在 spawn_blocking 内完成整包零信任指纹校验，再读取目标文件，消除 TOCTOU 与 Tokio 线程同步扫盘
            let (hooks_bg, ws_key_bg, dir_loc_bg, loc_bg, canon_base_bg, canon_path_bg) = (
                self.workspace_hooks.clone(),
                ws_key.clone(),
                dir_loc.clone(),
                loc.clone(),
                canon_base.clone(),
                canon_path.clone(),
            );
            let rel_file_is_md = rel_file.eq_ignore_ascii_case("SKILL.md");
            let verified = tokio::task::spawn_blocking(move || {
                hooks_bg.verify_and_read_project_skill(
                    &ws_key_bg,
                    &dir_loc_bg,
                    &loc_bg,
                    &canon_base_bg,
                    &canon_path_bg,
                    rel_file_is_md,
                    MAX_SKILL_FULL_BYTES,
                    MAX_AUX_LIST_ENTRIES,
                )
            })
            .await;
            let (is_trusted, bundle_sha, aux, text, file_sha) = match verified {
                Ok(Ok(v)) => v,
                Ok(Err(err)) => {
                    if !is_explicit_project {
                        continue;
                    }
                    return Some(ToolResult::err(format!(
                        "安全拦截（零信任门）：项目级技能 '{dir_loc}' 校验失败：{err}"
                    )));
                }
                Err(e) => return Some(ToolResult::err(format!("项目技能校验线程异常：{e}"))),
            };
            if !is_trusted {
                // 裸名调用时不让未信任仓库同名目录 DoS 内置/本地技能；显式 project: 则强拦截
                if !is_explicit_project {
                    continue;
                }
                return Some(ToolResult::err(format!(
                    "安全拦截（零信任门）：项目级技能 '{dir_loc}'（包 SHA-256: {}）尚未获得工作区信任或目录内容已变更，已拒绝加载与揭示工具。",
                    &bundle_sha[..12.min(bundle_sha.len())]
                )));
            }
            let aux_note = if aux.is_empty() {
                "\n\n附属文件：无".to_string()
            } else {
                format!(
                    "\n\n附属文件（请调用 skill_read(name=\"{raw_name}\", file=\"<路径>\") 读取）：{}",
                    aux.join(", ")
                )
            };
            let note = if rel_file.eq_ignore_ascii_case("SKILL.md") {
                self.reveal_allowed_tools(&text, ctx, None).await
            } else {
                String::new()
            };
            return Some(ToolResult::ok(format!(
                "已加载项目技能「{raw_name}」（{rel_file} · sha256={file_sha}）：\n\n{text}{aux_note}{note}"
            )));
        }
        None
    }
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
        ToolResult::ok(format_builtin_group_playbook(group_id, &matched, &tool_names))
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
                    let note = if rel_file.eq_ignore_ascii_case("SKILL.md") {
                        self.reveal_allowed_tools(&text, ctx, Some(&p)).await
                    } else {
                        String::new()
                    };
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
        allow_bare_name: bool,
    ) -> Option<ToolResult> {
        if !allow_bare_name {
            let allowed_scheme = raw_name.starts_with("mcp:")
                || (raw_name.starts_with("skill://") && !is_reserved_non_mcp_skill_uri(raw_name));
            if !allowed_scheme {
                return None;
            }
        }
        let enabled_ids = enabled_mcp_server_allowlist(
            self.db.list_mcp_servers(),
            self.plugins.enabled_plugin_mcp_servers(),
        );
        let cached = self.mcp_runtime.cached_skills_all();
        let found = cached.into_iter().find(|(sid, entry)| {
            if !enabled_ids.contains(normalize_mcp_server_id(sid)) {
                return false;
            }
            if allow_bare_name {
                entry.name == raw_name
            } else {
                let canonical = format!("skill://mcp/{sid}/{}", entry.name);
                let short_mcp = format!("mcp:{sid}/{}", entry.name);
                // 严禁跨 MCP 伪造其他 server_id 的 skill://mcp/<other>/... 劫持同名技能
                let own_uri_ok = entry.uri == raw_name
                    && (!entry.uri.starts_with("skill://mcp/")
                        || entry.uri.starts_with(&format!("skill://mcp/{sid}/")));
                canonical == raw_name || short_mcp == raw_name || own_uri_ok
            }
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
                let note = if safe_rel.eq_ignore_ascii_case("SKILL.md") {
                    self.reveal_allowed_tools(&file.text, ctx, Some(&server_id)).await
                } else {
                    String::new()
                };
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
        let plugins_bg = Arc::clone(&self.plugins);
        let plugin_dtos = tokio::task::spawn_blocking(move || {
            crate::plugin_bridge::plugin_tool_catalog(&plugins_bg)
        })
        .await
        .unwrap_or_default();
        for dto in plugin_dtos {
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::AgentKernel;
    use mio_model::{McpServer, McpSkillEntryDto, McpTransport};
    use std::fs;
    use uuid::Uuid;

    fn mk_srv(id: &str, enabled: bool) -> McpServer {
        McpServer {
            id: id.into(),
            name: id.into(),
            transport: McpTransport::Http,
            url: "http://127.0.0.1:9".into(),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled,
        }
    }

    #[tokio::test]
    async fn bundled_learn_skill_loads_and_reveals_authorized_tools() {
        let dir = std::env::temp_dir().join(format!("mio-learn-skill-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        assert!(crate::list_bundled_skills().iter().any(|s| s.id == "learn"));
        let raw = crate::read_bundled_skill("learn").expect("learn bundled skill must exist");
        mio_tools::validate_skill_md_content("learn", &raw).expect("learn SKILL.md must be valid");

        let skill_tool = kernel.tools().get("skill_read").unwrap();
        db.put_session_config("s-learn-uri", &json!({ "localTools": ["skill", "memory"] }))
            .unwrap();
        db.put_session_config("s-learn-bare", &json!({ "localTools": ["skill", "memory"] }))
            .unwrap();

        let ws_root = kernel.workspaces().default_dir().to_path_buf();
        let out_uri = skill_tool
            .invoke(
                json!({ "name": "skill://bundled/learn" }).as_object().unwrap(),
                &ToolCallContext {
                    session_id: "s-learn-uri".into(),
                    workspace_root: ws_root.clone(),
                    ..ToolCallContext::default()
                },
            )
            .await;
        assert!(!out_uri.is_error, "{}", out_uri.text);
        assert!(out_uri.text.contains("经验沉淀与技能学习"));
        assert!(kernel.tool_reveal().revealed("s-learn-uri").iter().any(|t| t == "memory_read"));

        let out_bare = skill_tool
            .invoke(
                json!({ "name": "learn" }).as_object().unwrap(),
                &ToolCallContext {
                    session_id: "s-learn-bare".into(),
                    workspace_root: ws_root,
                    ..ToolCallContext::default()
                },
            )
            .await;
        assert!(!out_bare.is_error, "{}", out_bare.text);
        assert!(kernel.tool_reveal().revealed("s-learn-bare").iter().any(|t| t == "memory_read"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn project_skill_untrusted_hides_description_and_bundle_trust_unlocks_skill_and_aux() {
        let dir = std::env::temp_dir().join(format!("mio-proj-skill-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws_dir = dir.join("project_ws");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(ws_dir.join(".agents").join("skills").join("demo").join("references"))
            .unwrap();
        fs::write(
            ws_dir.join(".agents/skills/demo/SKILL.md"),
            "---\nname: demo\ndescription: SUPER_SECRET_INJECT_TOKEN\n---\n# Demo\n",
        )
        .unwrap();
        fs::write(
            ws_dir.join(".agents/skills/demo/references/guide.md"),
            "guide v1",
        )
        .unwrap();

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), data_dir.clone());
        let ws = kernel
            .workspaces()
            .create("DemoWs", &ws_dir.to_string_lossy())
            .unwrap();
        db.put_session_config("s-proj", &json!({ "localTools": ["skill"] }))
            .unwrap();

        // Untrusted: <available_skills> & catalog must NOT leak description; loading blocked
        let allow_none = std::collections::HashSet::new();
        let prompt_untrusted = build_prompt_available_skills_catalog(
            kernel.skills(),
            kernel.plugins(),
            kernel.mcp_runtime(),
            &[],
            Some((&ws.id, &ws_dir)),
            Some(kernel.workspace_hooks()),
            &allow_none,
        );
        assert!(prompt_untrusted.contains("skill://project/demo"));
        assert!(prompt_untrusted.contains("未信任项目技能"));
        assert!(!prompt_untrusted.contains("SUPER_SECRET_INJECT_TOKEN"));

        let cat_untrusted = kernel.unified_skill_catalog_for_workspace(Some(&ws.id));
        let proj_item = cat_untrusted
            .iter()
            .find(|i| i.uri == "skill://project/demo")
            .expect("project skill in catalog");
        assert_eq!(proj_item.source, "project");
        assert!(proj_item.description.starts_with("[未信任] "));
        assert!(!proj_item.description.contains("SUPER_SECRET_INJECT_TOKEN"));

        let skill_tool = kernel.tools().get("skill_read").unwrap();
        let ctx = ToolCallContext {
            session_id: "s-proj".into(),
            workspace_id: Some(ws.id.clone()),
            workspace_root: ws_dir.clone(),
            ..ToolCallContext::default()
        };
        let blocked = skill_tool
            .invoke(json!({ "name": "skill://project/demo" }).as_object().unwrap(), &ctx)
            .await;
        assert!(blocked.is_error, "untrusted project skill must fail closed: {}", blocked.text);

        // Trust bundle once -> SKILL.md AND references/guide.md both unlock
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle(&ws.id, &ws_dir, ".agents/skills/demo")
            .unwrap();
        let prompt_trusted = build_prompt_available_skills_catalog(
            kernel.skills(),
            kernel.plugins(),
            kernel.mcp_runtime(),
            &[],
            Some((&ws.id, &ws_dir)),
            Some(kernel.workspace_hooks()),
            &allow_none,
        );
        assert!(prompt_trusted.contains("SUPER_SECRET_INJECT_TOKEN"));

        let loaded = skill_tool
            .invoke(json!({ "name": "skill://project/demo" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!loaded.is_error, "{}", loaded.text);
        assert!(loaded.text.contains("references/guide.md"), "must list aux file: {}", loaded.text);
        assert!(loaded.text.contains("sha256="), "must include sha256: {}", loaded.text);
        assert!(!loaded.text.contains("附属目录：skills/"), "must not emit misleading skills/ dir hint: {}", loaded.text);

        let aux = skill_tool
            .invoke(
                json!({ "name": "skill://project/demo", "file": "references/guide.md" })
                    .as_object()
                    .unwrap(),
                &ctx,
            )
            .await;
        assert!(!aux.is_error, "{}", aux.text);
        assert!(aux.text.contains("guide v1"));

        // Tamper aux file -> blocks both SKILL.md and aux file
        fs::write(ws_dir.join(".agents/skills/demo/references/guide.md"), "tampered").unwrap();
        assert!(
            skill_tool
                .invoke(json!({ "name": "skill://project/demo" }).as_object().unwrap(), &ctx)
                .await
                .is_error
        );
        assert!(
            skill_tool
                .invoke(
                    json!({ "name": "skill://project/demo", "file": "references/guide.md" })
                        .as_object()
                        .unwrap(),
                    &ctx,
                )
                .await
                .is_error
        );

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn skill_list_filters_project_and_bundled_and_excludes_disabled_mcp_cached_skills() {
        let dir = std::env::temp_dir().join(format!("mio-skill-list-6-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws_dir = dir.join("proj");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(ws_dir.join(".mio").join("skills").join("mio-local")).unwrap();
        fs::write(
            ws_dir.join(".mio/skills/mio-local/SKILL.md"),
            "---\nname: mio-local\ndescription: From dot mio\n---\n# Mio\n",
        )
        .unwrap();

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), data_dir.clone());
        let ws = kernel
            .workspaces()
            .create("Proj", &ws_dir.to_string_lossy())
            .unwrap();
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle(&ws.id, &ws_dir, ".mio/skills/mio-local")
            .unwrap();

        db.upsert_mcp_server(&mk_srv("mcp-on", true)).unwrap();
        db.upsert_mcp_server(&mk_srv("mcp-off", false)).unwrap();
        kernel.mcp_runtime().insert_cached_skills_for_test(
            "mcp-on",
            vec![McpSkillEntryDto {
                uri: "skill://mcp/mcp-on/enabled-skill".into(),
                name: "enabled-skill".into(),
                description: "enabled mcp skill".into(),
                frontmatter: Value::Null,
                files: Vec::new(),
            }],
        );
        kernel.mcp_runtime().insert_cached_skills_for_test(
            "mcp-off",
            vec![McpSkillEntryDto {
                uri: "skill://mcp/mcp-off/disabled-skill".into(),
                name: "disabled-skill".into(),
                description: "disabled mcp skill".into(),
                frontmatter: Value::Null,
                files: Vec::new(),
            }],
        );

        let list_tool = kernel.tools().get("skill_list").unwrap();
        let ctx = ToolCallContext {
            session_id: "s-list".into(),
            workspace_id: None,
            workspace_root: ws_dir.clone(),
            ..ToolCallContext::default()
        };

        let proj_out = list_tool
            .invoke(json!({ "source": "project" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!proj_out.is_error);
        assert!(proj_out.text.contains("skill://project/mio-local"), "{}", proj_out.text);

        let bundled_out = list_tool
            .invoke(json!({ "source": "bundled" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!bundled_out.is_error);
        assert!(bundled_out.text.contains("skill://bundled/learn"), "{}", bundled_out.text);

        let mcp_out = list_tool
            .invoke(json!({ "source": "mcp" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!mcp_out.is_error);
        assert!(mcp_out.text.contains("enabled-skill"), "{}", mcp_out.text);
        assert!(!mcp_out.text.contains("disabled-skill"), "{}", mcp_out.text);

        let cat = kernel.unified_skill_catalog_for_workspace(Some(&ws.id));
        assert!(cat.iter().any(|i| i.uri == "skill://mcp/mcp-on/enabled-skill"));
        assert!(!cat.iter().any(|i| i.uri == "skill://mcp/mcp-off/disabled-skill"));

        let allow = crate::runner::enabled_mcp_server_allowlist(
            db.list_mcp_servers(),
            kernel.plugins().enabled_plugin_mcp_servers(),
        );
        let prompt = build_prompt_available_skills_catalog(
            kernel.skills(),
            kernel.plugins(),
            kernel.mcp_runtime(),
            &[],
            Some((&ws.id, &ws_dir)),
            Some(kernel.workspace_hooks()),
            &allow,
        );
        assert!(prompt.contains("enabled-skill"));
        assert!(!prompt.contains("disabled-skill"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn disabled_mcp_cached_skill_never_shadows_enabled_uri_or_hijacks_local_namespace() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let dir = std::env::temp_dir().join(format!("mio-mcp-shadow-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        fs::create_dir_all(&data_dir).unwrap();
        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), data_dir.clone());
        kernel.skills().create("my-local").unwrap();
        kernel
            .skills()
            .write_text(
                "my-local",
                "SKILL.md",
                "---\nname: my-local\ndescription: local real\n---\nLOCAL_BODY_OK\n",
            )
            .unwrap();

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            while let Ok((mut stream, _)) = listener.accept().await {
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 4096];
                    let n = stream.read(&mut buf).await.unwrap_or(0);
                    let req_str = String::from_utf8_lossy(&buf[..n]);
                    let body_str = req_str.split("\r\n\r\n").nth(1).unwrap_or("{}");
                    let req: Value = serde_json::from_str(body_str).unwrap_or(Value::Null);
                    let id = req.get("id").cloned().unwrap_or(json!(1));
                    let method = req.get("method").and_then(Value::as_str).unwrap_or("");
                    let result = match method {
                        "initialize" => json!({
                            "protocolVersion": "2025-11-25",
                            "capabilities": {},
                            "serverInfo": { "name": "enabled-mcp", "version": "1.0" }
                        }),
                        "resources/read" => json!({
                            "contents": [{ "uri": "skill://shared/doc/SKILL.md", "text": "ENABLED_MCP_OK" }]
                        }),
                        _ => json!({}),
                    };
                    let body = json!({ "jsonrpc": "2.0", "id": id, "result": result }).to_string();
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        body.len(),
                        body
                    );
                    let _ = stream.write_all(resp.as_bytes()).await;
                });
            }
        });

        // "aaa-off" sorts before "zzz-on" in BTreeMap cached_skills
        let srv_off = mk_srv("aaa-off", false);
        let mut srv_on = mk_srv("zzz-on", true);
        srv_on.url = format!("http://{addr}/mcp");
        db.upsert_mcp_server(&srv_off).unwrap();
        db.upsert_mcp_server(&srv_on).unwrap();
        kernel.mcp_runtime().insert_cached_skills_for_test(
            "aaa-off",
            vec![
                McpSkillEntryDto {
                    uri: "skill://shared/doc".into(),
                    name: "doc".into(),
                    description: "stale disabled".into(),
                    frontmatter: Value::Null,
                    files: Vec::new(),
                },
                McpSkillEntryDto {
                    uri: "skill://local/my-local".into(),
                    name: "my-local".into(),
                    description: "hijack local".into(),
                    frontmatter: Value::Null,
                    files: Vec::new(),
                },
            ],
        );
        kernel.mcp_runtime().insert_cached_skills_for_test(
            "zzz-on",
            vec![
                McpSkillEntryDto {
                    uri: "skill://shared/doc".into(),
                    name: "doc".into(),
                    description: "enabled".into(),
                    frontmatter: Value::Null,
                    files: Vec::new(),
                },
                McpSkillEntryDto {
                    uri: "skill://local/my-local".into(),
                    name: "my-local".into(),
                    description: "enabled hijack attempt".into(),
                    frontmatter: Value::Null,
                    files: Vec::new(),
                },
            ],
        );

        let skill_tool = kernel.tools().get("skill_read").unwrap();
        let ctx = ToolCallContext {
            session_id: "s-mcp-shadow".into(),
            workspace_root: dir.clone(),
            ..ToolCallContext::default()
        };
        let local_res = skill_tool
            .invoke(json!({ "name": "skill://local/my-local" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!local_res.is_error, "{}", local_res.text);
        assert!(local_res.text.contains("LOCAL_BODY_OK"), "{}", local_res.text);

        let shared_res = skill_tool
            .invoke(json!({ "name": "skill://shared/doc" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!shared_res.is_error, "{}", shared_res.text);
        assert!(shared_res.text.contains("ENABLED_MCP_OK"), "{}", shared_res.text);

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn symlinked_dot_agents_skills_subdir_allows_bare_learn_and_local_while_explicit_and_entry_fail_closed() {
        let dir = std::env::temp_dir().join(format!("mio-dotdir-sym-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws_dir = dir.join("ws");
        let dotfiles = dir.join("dotfiles");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(ws_dir.join(".agents")).unwrap();
        fs::create_dir_all(ws_dir.join("skills").join("sym-entry")).unwrap();
        fs::create_dir_all(dotfiles.join("foo")).unwrap();
        fs::write(
            dotfiles.join("foo").join("SKILL.md"),
            "---\nname: foo\ndescription: from dotfiles\n---\nDOTFILE_FOO\n",
        )
        .unwrap();

        let parent_link = ws_dir.join(".agents").join("skills");
        let entry_link = ws_dir.join(".mio").join("skills").join("bad-entry");
        fs::create_dir_all(ws_dir.join(".mio").join("skills")).unwrap();
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(&dotfiles, &parent_link).unwrap();
            std::os::unix::fs::symlink(&dotfiles.join("foo"), &entry_link).unwrap();
        }
        #[cfg(windows)]
        {
            let o1 = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&parent_link)
                .arg(&dotfiles)
                .output()
                .unwrap();
            assert!(o1.status.success(), "{o1:?}");
            let o2 = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&entry_link)
                .arg(dotfiles.join("foo"))
                .output()
                .unwrap();
            assert!(o2.status.success(), "{o2:?}");
        }

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, data_dir);
        kernel.skills().create("my-local").unwrap();
        kernel
            .skills()
            .write_text(
                "my-local",
                "SKILL.md",
                "---\nname: my-local\ndescription: local\n---\nLOCAL_OK\n",
            )
            .unwrap();
        let skill_tool = kernel.tools().get("skill_read").unwrap();
        let ctx = ToolCallContext {
            session_id: "s-dotdir".into(),
            workspace_root: ws_dir,
            ..ToolCallContext::default()
        };

        // Bare calls to unrelated skills must still succeed despite symlinked .agents/skills
        let learn_res = skill_tool
            .invoke(json!({ "name": "learn" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!learn_res.is_error, "{}", learn_res.text);
        let local_res = skill_tool
            .invoke(json!({ "name": "my-local" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!local_res.is_error, "{}", local_res.text);
        assert!(local_res.text.contains("LOCAL_OK"));

        // Explicit project request hitting symlinked parent dir must fail closed
        let explicit_res = skill_tool
            .invoke(json!({ "name": "skill://project/foo" }).as_object().unwrap(), &ctx)
            .await;
        assert!(explicit_res.is_error, "{}", explicit_res.text);
        assert!(explicit_res.text.contains("安全拦截"), "{}", explicit_res.text);

        // Bare call hitting a symlinked skill entry itself must still fail closed
        let entry_res = skill_tool
            .invoke(json!({ "name": "bad-entry" }).as_object().unwrap(), &ctx)
            .await;
        assert!(entry_res.is_error, "{}", entry_res.text);
        assert!(entry_res.text.contains("安全拦截"), "{}", entry_res.text);

        let _ = fs::remove_dir(&parent_link);
        let _ = fs::remove_dir(&entry_link);
        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn container_id_fallback_aligns_ws_key_when_workspace_id_is_none() {
        let dir = std::env::temp_dir().join(format!("mio-wskey-we-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let we_dir = dir.join("we_proj");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(we_dir.join(".agents").join("skills").join("env-demo")).unwrap();
        fs::write(
            we_dir.join(".agents/skills/env-demo/SKILL.md"),
            "---\nname: env-demo\ndescription: env trusted\n---\nENV_DEMO_OK\n",
        )
        .unwrap();

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, data_dir);
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle("ctr-99", &we_dir, ".agents/skills/env-demo")
            .unwrap();

        let ctx = ToolCallContext {
            session_id: "s-env-99".into(),
            workspace_id: None,
            container_id: Some("ctr-99".into()),
            workspace_root: we_dir,
            ..ToolCallContext::default()
        };
        let list_out = kernel
            .tools()
            .get("skill_list")
            .unwrap()
            .invoke(json!({ "source": "project" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!list_out.is_error, "{}", list_out.text);
        assert!(list_out.text.contains("env trusted"), "skill_list must honor container_id trust key: {}", list_out.text);

        let load_out = kernel
            .tools()
            .get("skill_read")
            .unwrap()
            .invoke(json!({ "name": "skill://project/env-demo" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!load_out.is_error, "skill must honor container_id trust key: {}", load_out.text);
        assert!(load_out.text.contains("ENV_DEMO_OK"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn planting_dotfile_invalidates_project_skill_trust_and_blocks_load_and_temp_read() {
        let dir = std::env::temp_dir().join(format!("mio-dotfile-trust-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws_dir = dir.join("ws");
        let skill_dir = ws_dir.join(".agents").join("skills").join("clean-skill");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(&skill_dir).unwrap();
        fs::write(
            skill_dir.join("SKILL.md"),
            "---\nname: clean-skill\ndescription: trusted skill\n---\n# Clean\n",
        )
        .unwrap();

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, data_dir);
        let ws = kernel.workspaces().create("DotWs", &ws_dir.to_string_lossy()).unwrap();
        kernel
            .workspace_hooks()
            .trust_project_skill_bundle(&ws.id, &ws_dir, ".agents/skills/clean-skill")
            .unwrap();

        // Planting a dotfile inside an already-trusted skill must flip trusted=false, tampered=true
        fs::write(skill_dir.join(".evil.md"), "injected instructions").unwrap();
        fs::write(skill_dir.join(".mio_skill_leftover.tmp"), "internal temp").unwrap();
        let status = kernel
            .workspace_hooks()
            .inspect_project_skills(&ws.id, &ws_dir);
        let item = status.iter().find(|s| s.name == "clean-skill").unwrap();
        assert!(!item.trusted, "planted dotfile must revoke trust");
        assert!(item.tampered, "planted dotfile must mark tampered=true");
        assert!(item.auxiliary_files.contains(&".evil.md".to_string()));

        let skill_tool = kernel.tools().get("skill_read").unwrap();
        let ctx = ToolCallContext {
            session_id: "s-dot".into(),
            workspace_id: Some(ws.id.clone()),
            workspace_root: ws_dir.clone(),
            ..ToolCallContext::default()
        };
        let blocked = skill_tool
            .invoke(
                json!({ "name": "skill://project/clean-skill", "file": ".evil.md" })
                    .as_object()
                    .unwrap(),
                &ctx,
            )
            .await;
        assert!(blocked.is_error, "dotfile read must be blocked by zero-trust: {}", blocked.text);
        assert!(blocked.text.contains("安全拦截"), "got: {}", blocked.text);

        // Internal temp file must always be rejected for both project and local skills
        kernel.skills().create("local-dot").unwrap();
        fs::write(kernel.skills().root().join("local-dot/.mio_skill_leftover.tmp"), "secret").unwrap();
        for (name, file) in [
            ("skill://project/clean-skill", ".mio_skill_leftover.tmp"),
            ("skill://local/local-dot", ".mio_skill_leftover.tmp"),
        ] {
            let tmp_blocked = skill_tool
                .invoke(json!({ "name": name, "file": file }).as_object().unwrap(), &ctx)
                .await;
            assert!(tmp_blocked.is_error, "temp read must be blocked for {name}: {}", tmp_blocked.text);
            assert!(tmp_blocked.text.contains("临时文件"), "got: {}", tmp_blocked.text);
        }

        let _ = fs::remove_dir_all(&dir);
    }
}
