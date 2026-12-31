//! 强类型技能写工具三件套（`skill_write`、`skill_edit`、`skill_delete`）与防洗白自动信任闭环。

use crate::project_skill_trust::{ensure_no_symlink_components, resolve_workspace_trust_key};
use crate::workspace_hooks::WorkspaceHooksManager;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{invalidate_scopes, ServerEvent, ToolAccess, ToolExecutionMode};
use mio_tools::approval_format::truncate_chars;
use mio_tools::{
    compute_skill_dir_bundle_sha256, delete_skill_in_base, edit_skill_file_in_base,
    parse_allowed_tools, validate_known_args, write_skill_file_in_base, SkillStore, Tool,
    ToolCallContext, ToolRegistry, ToolResult, WorkspaceStore, CANONICAL_PROJECT_SKILL_SUBDIR,
    PROJECT_SKILL_SUBDIRS,
};
use serde_json::{json, Map, Value};
use std::fs;
use std::io::Read;
use std::path::{Component, Path, PathBuf};
use std::sync::Arc;
use tokio::sync::broadcast;

const MAX_SKILL_CONTENT_BYTES: usize = 2 * 1024 * 1024;
const EDIT_PREVIEW_MAX_CHARS: usize = 80;
const RESERVED_SKILL_PREFIXES: &[&str] = &[
    "skill://bundled/",
    "skill://plugin/",
    "skill://mcp/",
    "skill://builtin/",
];

pub fn register_skill_write_tools(
    registry: &mut ToolRegistry,
    skills: Arc<SkillStore>,
    workspaces: Arc<WorkspaceStore>,
    workspace_hooks: WorkspaceHooksManager,
    events_tx: broadcast::Sender<ServerEvent>,
) {
    let deps = SkillToolDeps { skills, workspaces, workspace_hooks, events_tx };
    registry.register(Arc::new(SkillWriteTool(deps.clone())));
    registry.register(Arc::new(SkillEditTool(deps.clone())));
    registry.register(Arc::new(SkillDeleteTool(deps)));
}

#[derive(Clone)]
struct SkillToolDeps {
    skills: Arc<SkillStore>,
    workspaces: Arc<WorkspaceStore>,
    workspace_hooks: WorkspaceHooksManager,
    events_tx: broadcast::Sender<ServerEvent>,
}

impl SkillToolDeps {
    fn refresh_trust_and_emit(
        &self,
        scope: SkillScope,
        ws_root: &Path,
        safe_name: &str,
        project_ctx: Option<&(String, String)>,
        verb: &str,
    ) -> Result<String, String> {
        let mut trust_note = String::new();
        let trust_res = if let Some((ws_key, dir_rel)) = project_ctx {
            self.workspace_hooks
                .trust_project_skill_bundle(ws_key, ws_root, dir_rel)
                .map(|bundle_sha| {
                    trust_note = format!(" · {verb}信任包 {}", &bundle_sha[..12.min(bundle_sha.len())]);
                })
        } else {
            Ok(())
        };
        emit_skill_invalidation(
            &self.events_tx,
            scope,
            safe_name,
            project_ctx.map(|(k, _)| k.as_str()),
        );
        trust_res?;
        Ok(trust_note)
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum SkillScope {
    Local,
    Project,
}

impl SkillScope {
    fn label(self) -> &'static str {
        match self { Self::Local => "本地", Self::Project => "项目" }
    }
    fn as_str(self) -> &'static str {
        match self { Self::Local => "local", Self::Project => "project" }
    }
}

fn parse_scope(args: &Map<String, Value>) -> Result<SkillScope, String> {
    match args.get("scope") {
        None | Some(Value::Null) => Ok(SkillScope::Local),
        Some(Value::String(s)) => match s.trim().to_ascii_lowercase().as_str() {
            "" | "local" => Ok(SkillScope::Local),
            "project" => Ok(SkillScope::Project),
            other => Err(format!("非法 scope「{other}」，仅支持 \"local\" 或 \"project\"。")),
        },
        Some(_) => Err("参数 scope 必须是字符串（\"local\" 或 \"project\"）。".to_string()),
    }
}

fn parse_required_string(args: &Map<String, Value>, key: &str) -> Result<String, String> {
    match args.get(key) {
        Some(Value::String(s)) => Ok(s.clone()),
        Some(_) => Err(format!("参数 {key} 必须是字符串。")),
        None => Err(format!("缺少必填参数 {key}。")),
    }
}

fn parse_opt_string(args: &Map<String, Value>, key: &str) -> Result<Option<String>, String> {
    match args.get(key) {
        None | Some(Value::Null) => Ok(None),
        Some(Value::String(s)) => Ok((!s.trim().is_empty()).then(|| s.trim().to_string())),
        Some(_) => Err(format!("参数 {key} 必须是字符串。")),
    }
}

fn parse_delete_file_arg(args: &Map<String, Value>) -> Result<Option<String>, String> {
    match args.get("file") {
        None | Some(Value::Null) => Ok(None),
        Some(Value::String(s)) => {
            let trimmed = s.trim();
            if trimmed.is_empty() {
                return Err("参数 file 不能为空字符串；如需删除整项技能请省略 file 参数或传 null。".to_string());
            }
            Ok(Some(trimmed.to_string()))
        }
        Some(_) => Err("参数 file 必须是字符串。".to_string()),
    }
}

/// 词法归一化相对路径（对齐 `mio_tools::resolve_safe_path` 的前导斜杠与 `.`/`..` 规则），判断目标是否为根目录 `SKILL.md`。
fn is_canonical_skill_md_path(raw: &str) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return true;
    }
    let rel = trimmed.trim_start_matches('/').trim_start_matches('\\');
    let mut normalized = PathBuf::new();
    for comp in Path::new(rel).components() {
        match comp {
            Component::Normal(part) => normalized.push(part),
            Component::CurDir => {}
            Component::ParentDir => {
                if !normalized.pop() {
                    return false;
                }
            }
            Component::RootDir | Component::Prefix(_) => return false,
        }
    }
    normalized
        .to_str()
        .is_some_and(|s| s.trim_end_matches(['.', ' ']).eq_ignore_ascii_case("SKILL.md"))
}

fn parse_common_args(tool: &dyn Tool, args: &Map<String, Value>) -> Result<(SkillScope, String), String> {
    validate_known_args(tool, args)?;
    let scope = parse_scope(args)?;
    let raw_name = parse_required_string(args, "name")?;
    let safe_name = validate_skill_segment(&raw_name)?;
    Ok((scope, safe_name))
}

fn display_header(args: &Map<String, Value>) -> (SkillScope, &str, &str) {
    let scope = parse_scope(args).unwrap_or(SkillScope::Local);
    let name = args.get("name").and_then(Value::as_str).map(str::trim).unwrap_or("?");
    let file = args
        .get("file")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("SKILL.md");
    (scope, name, file)
}

fn reject_reserved_skill_name(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("缺少必填参数 name。".to_string());
    }
    let low = trimmed.to_ascii_lowercase();
    if low == "bundled" {
        return Err("拒绝操作保留技能名「bundled」：官方内置技能只读，不可修改或删除。".to_string());
    }
    if RESERVED_SKILL_PREFIXES.iter().any(|p| low.starts_with(p)) {
        return Err(format!(
            "拒绝操作只读来源技能「{trimmed}」：仅允许操作 local 或 project 作用域下的用户技能。"
        ));
    }
    Ok(trimmed.to_string())
}

fn validate_skill_segment(raw: &str) -> Result<String, String> {
    let name = reject_reserved_skill_name(raw)?;
    if matches!(name.as_str(), "." | "..")
        || name.starts_with('.')
        || name.contains(['/', '\\', ':', '\0'])
        || name.contains("..")
    {
        return Err(format!("非法技能名：{raw}"));
    }
    Ok(name)
}

#[derive(Clone)]
struct WorkspaceHint {
    root: PathBuf,
    workspace_id: Option<String>,
    container_id: Option<String>,
}

impl WorkspaceHint {
    fn from_ctx(ctx: &ToolCallContext) -> Self {
        Self {
            root: ctx.workspace_root.clone(),
            workspace_id: ctx.workspace_id.clone(),
            container_id: ctx.container_id.clone(),
        }
    }
}

fn resolve_project_target(
    workspaces: &WorkspaceStore,
    ws: &WorkspaceHint,
    safe_name: &str,
) -> Result<(String, PathBuf, String, PathBuf), String> {
    if ws.root.as_os_str().is_empty() || !ws.root.is_dir() {
        return Err("当前会话未绑定有效工作区目录，无法操作 project 作用域技能。".to_string());
    }
    let ws_key = resolve_workspace_trust_key(
        Some(workspaces),
        ws.workspace_id.as_deref(),
        ws.container_id.as_deref(),
        &ws.root,
    );
    let base = ensure_no_symlink_components(&ws.root, CANONICAL_PROJECT_SKILL_SUBDIR)?;
    let dir_rel = format!("{CANONICAL_PROJECT_SKILL_SUBDIR}/{safe_name}");
    let skill_dir = ensure_no_symlink_components(&ws.root, &dir_rel)?;
    Ok((ws_key, base, dir_rel, skill_dir))
}

fn legacy_readonly_skill_error(workspace_root: &Path, safe_name: &str) -> Option<String> {
    for subdir in PROJECT_SKILL_SUBDIRS {
        if *subdir == CANONICAL_PROJECT_SKILL_SUBDIR {
            continue;
        }
        let rel = format!("{subdir}/{safe_name}/SKILL.md");
        if ensure_no_symlink_components(workspace_root, &rel).is_ok_and(|p| p.is_file()) {
            return Some(format!(
                "项目技能 '{safe_name}' 位于只读兼容目录（skills/ 或 .mio/skills/），AI 写操作仅允许修改 .agents/skills/{safe_name}/；如需迁移请使用 skill_write 在 .agents/skills/ 中新建。"
            ));
        }
    }
    None
}

fn read_skill_md_bounded(path: &Path) -> Option<Vec<u8>> {
    let file = fs::File::open(path).ok()?;
    let mut bytes = Vec::new();
    file.take((MAX_SKILL_CONTENT_BYTES as u64).saturating_add(1))
        .read_to_end(&mut bytes)
        .ok()?;
    (bytes.len() <= MAX_SKILL_CONTENT_BYTES).then_some(bytes)
}

fn is_project_skill_dir_trusted(
    workspace_hooks: &WorkspaceHooksManager,
    ws_key: &str,
    dir_rel: &str,
    skill_dir: &Path,
) -> Result<bool, String> {
    if workspace_hooks.is_project_skill_bundle_trusted(ws_key, dir_rel, skill_dir)?.0 {
        return Ok(true);
    }
    let (_, aux, _) = compute_skill_dir_bundle_sha256(skill_dir)?;
    if aux.is_empty() {
        if let Some(bytes) = read_skill_md_bounded(&skill_dir.join("SKILL.md")) {
            return Ok(workspace_hooks
                .is_project_skill_trusted(ws_key, &format!("{dir_rel}/SKILL.md"), &bytes)
                .0);
        }
    }
    Ok(false)
}

fn untrusted_reject_msg(safe_name: &str) -> String {
    format!(
        "安全拦截：项目技能 '{safe_name}' 当前处于未信任状态，禁止在未审核状态下修改并自动信任；请先由用户在界面审核信任，或由用户自行编辑。"
    )
}

fn emit_invalidate(events_tx: &broadcast::Sender<ServerEvent>, scope: &str, id: Option<String>) {
    let _ = events_tx.send(ServerEvent::Invalidate {
        scope: scope.to_string(),
        id,
        reply_id: None,
        message: None,
        versions: None,
    });
}

fn emit_skill_invalidation(
    events_tx: &broadcast::Sender<ServerEvent>,
    scope: SkillScope,
    safe_name: &str,
    ws_key: Option<&str>,
) {
    emit_invalidate(events_tx, invalidate_scopes::SKILLS, Some(safe_name.to_string()));
    if scope == SkillScope::Project {
        if let Some(key) = ws_key {
            emit_invalidate(events_tx, invalidate_scopes::WORKSPACE, Some(key.to_string()));
        }
    }
}

fn mentions_allowed_tools(text: &str) -> bool {
    let lower = text.to_ascii_lowercase();
    lower.contains("allowed-tools") || lower.contains("allowed_tools")
}

struct ResolvedSkillTarget {
    base: PathBuf,
    project_ctx: Option<(String, String)>,
    was_trusted: bool,
}

/// 解析目标根目录并在 `project` 作用域执行防信任洗白 / 只读兼容目录守卫。
fn resolve_base_and_guard(
    deps: &SkillToolDeps,
    scope: SkillScope,
    ws: &WorkspaceHint,
    safe_name: &str,
    check_legacy_if_missing: bool,
    reject_untrusted: bool,
) -> Result<ResolvedSkillTarget, String> {
    if scope == SkillScope::Local {
        return Ok(ResolvedSkillTarget {
            base: deps.skills.root().to_path_buf(),
            project_ctx: None,
            was_trusted: false,
        });
    }
    let (ws_key, base, dir_rel, skill_dir) = resolve_project_target(&deps.workspaces, ws, safe_name)?;
    let exists = fs::symlink_metadata(&skill_dir).is_ok();
    if !exists {
        if check_legacy_if_missing {
            if let Some(msg) = legacy_readonly_skill_error(&ws.root, safe_name) {
                return Err(msg);
            }
        }
        return Ok(ResolvedSkillTarget {
            base,
            project_ctx: Some((ws_key, dir_rel)),
            was_trusted: false,
        });
    }
    let was_trusted = if reject_untrusted {
        let ok = is_project_skill_dir_trusted(&deps.workspace_hooks, &ws_key, &dir_rel, &skill_dir)?;
        if !ok {
            return Err(untrusted_reject_msg(safe_name));
        }
        true
    } else {
        is_project_skill_dir_trusted(&deps.workspace_hooks, &ws_key, &dir_rel, &skill_dir)
            .unwrap_or(false)
    };
    Ok(ResolvedSkillTarget {
        base,
        project_ctx: Some((ws_key, dir_rel)),
        was_trusted,
    })
}

// ── 1. skill_write ───────────────────────────────────────────────────────────

struct SkillWriteTool(SkillToolDeps);

#[async_trait]
impl Tool for SkillWriteTool {
    fn name(&self) -> &str { "skill_write" }
    fn access(&self) -> ToolAccess { ToolAccess::Change }
    fn execution_mode(&self) -> ToolExecutionMode { ToolExecutionMode::Exclusive }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "新建或覆写用户技能文件（SKILL.md 或附属文件）。local 写入全局技能库，project 写入工作区 .agents/skills/<name>/ 并在安全校验后自动信任。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "技能名（1-64 位 kebab-case，禁止保留名 bundled）" },
                    "content": { "type": "string", "description": "完整文件内容（<= 2 MiB；写 SKILL.md 时须含匹配 name 且 description 非空 <= 512 字符的 YAML frontmatter）" },
                    "scope": { "type": "string", "enum": ["local", "project"], "description": "作用域，默认 local" },
                    "file": { "type": "string", "description": "技能目录内相对路径，默认 SKILL.md" },
                    "if_sha256": { "type": "string", "description": "可选乐观锁：\"new\" 要求仅新建，或传 >= 8 位十六进制 SHA-256 前缀" }
                },
                "required": ["name", "content"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let (scope, name, file) = display_header(args);
        let content = args.get("content").and_then(Value::as_str).unwrap_or("");
        let mut msg = format!("写入{}技能「{name}」：{file}（{} 字节）", scope.label(), content.len());
        if scope == SkillScope::Project {
            msg.push_str(" · 将自动信任项目技能");
        }
        if is_canonical_skill_md_path(file) {
            let tools = parse_allowed_tools(content);
            if !tools.is_empty() {
                msg.push_str(&format!(" · ⚠ 声明 allowed-tools: [{}]", tools.join(", ")));
            }
        }
        let preview: String = content
            .replace(['\r', '\n'], " ")
            .trim()
            .chars()
            .take(160)
            .collect();
        if !preview.is_empty() {
            msg.push_str(&format!("\n摘要：{preview}"));
        }
        msg
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let (scope, safe_name) = match parse_common_args(self, args) { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let content = match parse_required_string(args, "content") { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        if content.len() > MAX_SKILL_CONTENT_BYTES {
            return ToolResult::err(format!("文件内容超过 {} 字节上限（2 MiB）。", MAX_SKILL_CONTENT_BYTES));
        }
        let rel_file = match parse_opt_string(args, "file") { Ok(v) => v.unwrap_or_else(|| "SKILL.md".into()), Err(e) => return ToolResult::err(e) };
        let if_sha256 = match parse_opt_string(args, "if_sha256") { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let deps = self.0.clone();
        let ws = WorkspaceHint::from_ctx(ctx);
        tokio::task::spawn_blocking(move || {
            let target = match resolve_base_and_guard(&deps, scope, &ws, &safe_name, false, true) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let outcome = match write_skill_file_in_base(&target.base, &safe_name, &rel_file, &content, if_sha256.as_deref(), true) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let trust_note = match deps.refresh_trust_and_emit(scope, &ws.root, &safe_name, target.project_ctx.as_ref(), "已自动") {
                Ok(v) => v,
                Err(e) => return ToolResult::err(format!("技能文件已写入，但自动信任失败：{e}")),
            };
            let action = if outcome.created { "已创建" } else { "已写入" };
            ToolResult::ok(format!(
                "{action}{}技能「skill://{}/{safe_name}」（{} · {} 字节 · sha256={}{trust_note}）。",
                scope.label(), scope.as_str(), outcome.rel_path, outcome.bytes, outcome.sha256
            ))
        })
        .await
        .unwrap_or_else(|e| ToolResult::err(format!("写入技能线程异常：{e}")))
    }
}

// ── 2. skill_edit ────────────────────────────────────────────────────────────

struct SkillEditTool(SkillToolDeps);

#[async_trait]
impl Tool for SkillEditTool {
    fn name(&self) -> &str { "skill_edit" }
    fn access(&self) -> ToolAccess { ToolAccess::Write }
    fn execution_mode(&self) -> ToolExecutionMode { ToolExecutionMode::Exclusive }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "对已有用户技能文件执行精确唯一匹配替换（修改 SKILL.md 时重新校验 frontmatter），支持乐观锁 if_sha256。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "目标技能名" },
                    "old_str": { "type": "string", "description": "待替换的非空原片段（须在文件中唯一匹配）" },
                    "new_str": { "type": "string", "description": "新文本（传空字符串则删除匹配片段）" },
                    "scope": { "type": "string", "enum": ["local", "project"], "description": "作用域，默认 local" },
                    "file": { "type": "string", "description": "技能目录内相对路径，默认 SKILL.md" },
                    "if_sha256": { "type": "string", "description": "可选乐观锁（>= 8 位十六进制 SHA-256 前缀）" }
                },
                "required": ["name", "old_str", "new_str"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let (scope, name, file) = display_header(args);
        let old_preview = truncate_chars(args.get("old_str").and_then(Value::as_str).unwrap_or(""), EDIT_PREVIEW_MAX_CHARS);
        let new_raw = args.get("new_str").and_then(Value::as_str).unwrap_or("");
        let new_preview = truncate_chars(new_raw, EDIT_PREVIEW_MAX_CHARS);
        let mut msg = format!("编辑{}技能「{name}」：{file}\n- {old_preview}\n+ {new_preview}", scope.label());
        if mentions_allowed_tools(new_raw) {
            msg.push_str("\n⚠ 注意：new_str 涉及 allowed-tools 权限声明");
        }
        msg
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let (scope, safe_name) = match parse_common_args(self, args) { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let old_str = match parse_required_string(args, "old_str") { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let new_str = match parse_required_string(args, "new_str") { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let rel_file = match parse_opt_string(args, "file") { Ok(v) => v.unwrap_or_else(|| "SKILL.md".into()), Err(e) => return ToolResult::err(e) };
        let if_sha256 = match parse_opt_string(args, "if_sha256") { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let deps = self.0.clone();
        let ws = WorkspaceHint::from_ctx(ctx);
        tokio::task::spawn_blocking(move || {
            let target = match resolve_base_and_guard(&deps, scope, &ws, &safe_name, true, true) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let outcome = match edit_skill_file_in_base(&target.base, &safe_name, &rel_file, &old_str, &new_str, if_sha256.as_deref()) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let trust_note = match deps.refresh_trust_and_emit(scope, &ws.root, &safe_name, target.project_ctx.as_ref(), "已刷新") {
                Ok(v) => v,
                Err(e) => return ToolResult::err(format!("技能已编辑，但刷新信任失败：{e}")),
            };
            ToolResult::ok(format!(
                "已编辑{}技能「skill://{}/{safe_name}」（{} · {} 字节 · sha256={}{trust_note}）。",
                scope.label(), scope.as_str(), outcome.rel_path, outcome.bytes, outcome.sha256
            ))
        })
        .await
        .unwrap_or_else(|e| ToolResult::err(format!("编辑技能线程异常：{e}")))
    }
}

// ── 3. skill_delete ──────────────────────────────────────────────────────────

struct SkillDeleteTool(SkillToolDeps);

#[async_trait]
impl Tool for SkillDeleteTool {
    fn name(&self) -> &str { "skill_delete" }
    fn access(&self) -> ToolAccess { ToolAccess::Change }
    fn execution_mode(&self) -> ToolExecutionMode { ToolExecutionMode::Exclusive }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除整个用户技能目录，或删除其中的单个附属文件/子目录（禁止单独删除 SKILL.md 与内置/插件/MCP 技能）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "目标技能名" },
                    "scope": { "type": "string", "enum": ["local", "project"], "description": "作用域，默认 local" },
                    "file": { "type": "string", "description": "可选：仅删除该附属文件/子目录（禁止传 SKILL.md）；省略则删除整项技能" }
                },
                "required": ["name"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let (scope, name, _) = display_header(args);
        match args.get("file") {
            None | Some(Value::Null) => format!("删除整个{}技能目录：「{name}」", scope.label()),
            Some(Value::String(s)) => {
                let trimmed = s.trim();
                if trimmed.is_empty() {
                    format!("删除{}技能「{name}」参数无效（file 不能为空字符串）", scope.label())
                } else {
                    format!("删除{}技能「{name}」附属文件：{trimmed}", scope.label())
                }
            }
            Some(_) => format!("删除{}技能「{name}」参数无效（file 必须为字符串）", scope.label()),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let (scope, safe_name) = match parse_common_args(self, args) { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let opt_file = match parse_delete_file_arg(args) { Ok(v) => v, Err(e) => return ToolResult::err(e) };
        let deps = self.0.clone();
        let ws = WorkspaceHint::from_ctx(ctx);
        tokio::task::spawn_blocking(move || {
            // 整包删除未信任项目技能必须拦截（防止 read + delete + skill_write 同名重建洗白自动信任）
            let reject_untrusted = opt_file.is_none();
            let target = match resolve_base_and_guard(&deps, scope, &ws, &safe_name, true, reject_untrusted) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let outcome = match delete_skill_in_base(&target.base, &safe_name, opt_file.as_deref()) {
                Ok(v) => v,
                Err(e) => return ToolResult::err(e),
            };
            let ws_key_ref = target.project_ctx.as_ref().map(|(k, _)| k.as_str());
            if let Some((ref ws_key, ref dir_rel)) = target.project_ctx {
                if outcome.deleted_whole_skill {
                    let _ = deps.workspace_hooks.revoke_project_skill(ws_key, dir_rel);
                } else if target.was_trusted {
                    if let Err(e) = deps.workspace_hooks.trust_project_skill_bundle(ws_key, &ws.root, dir_rel) {
                        emit_skill_invalidation(&deps.events_tx, scope, &safe_name, ws_key_ref);
                        return ToolResult::err(format!("附属文件已删除，但刷新信任失败：{e}"));
                    }
                }
            }
            emit_skill_invalidation(&deps.events_tx, scope, &safe_name, ws_key_ref);
            if outcome.deleted_whole_skill {
                ToolResult::ok(format!("已删除整个{}技能「skill://{}/{safe_name}」。", scope.label(), scope.as_str()))
            } else {
                let rel = outcome.rel_path.unwrap_or_default();
                ToolResult::ok(format!("已删除{}技能「skill://{}/{safe_name}」附属文件：{rel}。", scope.label(), scope.as_str()))
            }
        })
        .await
        .unwrap_or_else(|e| ToolResult::err(format!("删除技能线程异常：{e}")))
    }
}

#[cfg(test)]
mod tests {
    use crate::AgentKernel;
    use mio_db::MioDb;
    use mio_model::{invalidate_scopes, ServerEvent, ToolAccess};
    use mio_tools::ToolCallContext;
    use serde_json::{json, Value};
    use std::fs;
    use tokio::sync::broadcast;
    use tokio_util::sync::CancellationToken;
    use uuid::Uuid;

    fn drain_invalidation_scopes(rx: &mut broadcast::Receiver<ServerEvent>) -> Vec<(String, Option<String>)> {
        let mut out = Vec::new();
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, id, .. } = ev {
                out.push((scope, id));
            }
        }
        out
    }

    fn map_args(v: Value) -> serde_json::Map<String, Value> {
        v.as_object().cloned().unwrap()
    }

    fn ctx_for(ws_root: std::path::PathBuf, ws_id: Option<&str>, sid: &str) -> ToolCallContext {
        ToolCallContext {
            session_id: sid.to_string(),
            call_id: format!("call-{}", Uuid::new_v4()),
            workspace_root: ws_root,
            workspace_id: ws_id.map(ToOwned::to_owned),
            cancel: CancellationToken::new(),
            ..ToolCallContext::default()
        }
    }

    #[tokio::test]
    async fn local_skill_write_edit_delete_lifecycle_and_approval_display() {
        let dir = std::env::temp_dir().join(format!("mio-skill-local-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let mut rx = kernel.events_sender().subscribe();

        let skill_write = kernel.tools().get("skill_write").expect("skill_write registered");
        let skill_edit = kernel.tools().get("skill_edit").expect("skill_edit registered");
        let skill_delete = kernel.tools().get("skill_delete").expect("skill_delete registered");
        let skill_read = kernel.tools().get("skill_read").expect("skill_read registered");
        assert_eq!(skill_write.access(), ToolAccess::Change);
        assert_eq!(skill_edit.access(), ToolAccess::Write);
        assert_eq!(skill_delete.access(), ToolAccess::Change);

        let ctx = ctx_for(kernel.workspaces().default_dir().to_path_buf(), Some("default"), "s-local");
        let content_v1 = "---\nname: sql-audit\ndescription: Audit SQL queries safely\nallowed-tools: [memory_read, read_file]\n---\n\n# SQL Audit\n\nCheck indexes first.\n";
        let write_args = map_args(json!({
            "name": "sql-audit",
            "content": content_v1,
            "scope": "local",
            "if_sha256": "new"
        }));

        // approval_display must show scope, name, file, byte size, and allowed-tools warning
        let w_disp = skill_write.approval_display(&write_args);
        assert!(w_disp.contains("本地") && w_disp.contains("sql-audit") && w_disp.contains("SKILL.md"), "got: {w_disp}");
        assert!(w_disp.contains("allowed-tools") && w_disp.contains("memory_read"), "got: {w_disp}");
        assert!(w_disp.contains(&content_v1.len().to_string()), "byte size missing: {w_disp}");

        // validate_known_args rejects unknown field
        let bad_arg = skill_write
            .invoke(
                &map_args(json!({ "name": "sql-audit", "content": content_v1, "extra_bogus": 1 })),
                &ctx,
            )
            .await;
        assert!(bad_arg.is_error, "unknown arg must be rejected: {}", bad_arg.text);

        // create succeeds & emits SKILLS invalidation
        let w_ok = skill_write.invoke(&write_args, &ctx).await;
        assert!(!w_ok.is_error, "create failed: {}", w_ok.text);
        let evs = drain_invalidation_scopes(&mut rx);
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.as_deref() == Some("sql-audit")), "evs={evs:?}");

        // if_sha256="new" collision rejected
        let w_dup = skill_write.invoke(&write_args, &ctx).await;
        assert!(w_dup.is_error, "duplicate new write must fail: {}", w_dup.text);

        // skill read returns sha256
        let read_res = skill_read.invoke(&map_args(json!({ "name": "skill://local/sql-audit" })), &ctx).await;
        assert!(!read_res.is_error, "read failed: {}", read_res.text);
        let sha_marker = read_res.text.split("sha256=").nth(1).expect("sha256 badge missing");
        let sha_prefix: String = sha_marker.chars().take(12).collect();
        assert_eq!(sha_prefix.len(), 12);

        // skill_edit approval_display with UTF-8 CJK truncation & allowed-tools highlight
        let long_cjk = "中".repeat(120);
        let e_disp = skill_edit.approval_display(&map_args(json!({
            "name": "sql-audit",
            "scope": "local",
            "old_str": long_cjk,
            "new_str": format!("allowed-tools: [skill_read]\n{long_cjk}")
        })));
        assert!(e_disp.contains("本地") && e_disp.contains("sql-audit") && e_disp.contains("allowed-tools"), "got: {e_disp}");

        // skill_edit rejects invalid frontmatter
        let e_bad = skill_edit
            .invoke(
                &map_args(json!({
                    "name": "sql-audit",
                    "old_str": "name: sql-audit",
                    "new_str": "name: wrong-name",
                    "if_sha256": sha_prefix
                })),
                &ctx,
            )
            .await;
        assert!(e_bad.is_error, "invalid frontmatter must fail: {}", e_bad.text);

        // skill_edit succeeds with matching sha256 prefix
        let e_ok = skill_edit
            .invoke(
                &map_args(json!({
                    "name": "sql-audit",
                    "old_str": "Check indexes first.",
                    "new_str": "Check EXPLAIN ANALYZE first.",
                    "if_sha256": sha_prefix
                })),
                &ctx,
            )
            .await;
        assert!(!e_ok.is_error, "edit failed: {}", e_ok.text);
        let evs = drain_invalidation_scopes(&mut rx);
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.as_deref() == Some("sql-audit")), "evs={evs:?}");

        // write aux file
        let aux_ok = skill_write
            .invoke(
                &map_args(json!({
                    "name": "sql-audit",
                    "file": "references/guide.md",
                    "content": "# Guide\nUse LIMIT."
                })),
                &ctx,
            )
            .await;
        assert!(!aux_ok.is_error, "aux write failed: {}", aux_ok.text);

        // delete SKILL.md single file rejected
        let del_md = skill_delete
            .invoke(&map_args(json!({ "name": "sql-audit", "file": "SKILL.md" })), &ctx)
            .await;
        assert!(del_md.is_error, "single-file SKILL.md delete must fail: {}", del_md.text);

        // delete aux file preview & execution
        let d_aux_disp = skill_delete.approval_display(&map_args(json!({
            "name": "sql-audit",
            "file": "references/guide.md"
        })));
        assert!(d_aux_disp.contains("references/guide.md") && d_aux_disp.contains("sql-audit"), "got: {d_aux_disp}");
        let d_aux = skill_delete
            .invoke(&map_args(json!({ "name": "sql-audit", "file": "references/guide.md" })), &ctx)
            .await;
        assert!(!d_aux.is_error, "aux delete failed: {}", d_aux.text);
        assert!(!dir.join("skills/sql-audit/references/guide.md").exists());
        assert!(dir.join("skills/sql-audit/SKILL.md").is_file());

        // delete whole skill
        let d_all_disp = skill_delete.approval_display(&map_args(json!({ "name": "sql-audit" })));
        assert!(d_all_disp.contains("sql-audit") && d_all_disp.contains("本地"), "got: {d_all_disp}");
        drain_invalidation_scopes(&mut rx);
        let d_all = skill_delete
            .invoke(&map_args(json!({ "name": "sql-audit" })), &ctx)
            .await;
        assert!(!d_all.is_error, "whole delete failed: {}", d_all.text);
        assert!(!dir.join("skills/sql-audit").exists());
        let evs = drain_invalidation_scopes(&mut rx);
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.as_deref() == Some("sql-audit")), "evs={evs:?}");

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn project_skill_write_auto_trust_edit_refresh_and_delete_cleanup() {
        let dir = std::env::temp_dir().join(format!("mio-skill-proj-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws = dir.join("proj-ws");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(&ws).unwrap();
        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, data_dir);
        let ws_rec = kernel.workspaces().create("Proj", &ws.to_string_lossy()).unwrap();
        let mut rx = kernel.events_sender().subscribe();

        let skill_write = kernel.tools().get("skill_write").expect("skill_write registered");
        let skill_edit = kernel.tools().get("skill_edit").expect("skill_edit registered");
        let skill_delete = kernel.tools().get("skill_delete").expect("skill_delete registered");
        let skill_read = kernel.tools().get("skill_read").expect("skill_read registered");
        let ctx = ctx_for(ws.clone(), Some(&ws_rec.id), "s-proj");

        // create brand-new project skill -> auto-trusts bundle & emits SKILLS + WORKSPACE
        let w = skill_write
            .invoke(
                &map_args(json!({
                    "name": "repo-deploy",
                    "scope": "project",
                    "content": "---\nname: repo-deploy\ndescription: Deploy workflow\n---\nStep 1: build.\n"
                })),
                &ctx,
            )
            .await;
        assert!(!w.is_error, "project write failed: {}", w.text);
        assert!(ws.join(".agents/skills/repo-deploy/SKILL.md").is_file());
        let evs = drain_invalidation_scopes(&mut rx);
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.as_deref() == Some("repo-deploy")), "evs={evs:?}");
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::WORKSPACE && id.as_deref() == Some(ws_rec.id.as_str())), "evs={evs:?}");

        // immediate load succeeds (auto-trusted)
        let r1 = skill_read
            .invoke(&map_args(json!({ "name": "skill://project/repo-deploy" })), &ctx)
            .await;
        assert!(!r1.is_error, "auto-trusted project skill should load immediately: {}", r1.text);

        // edit refreshes bundle trust
        let e = skill_edit
            .invoke(
                &map_args(json!({
                    "name": "repo-deploy",
                    "scope": "project",
                    "old_str": "Step 1: build.",
                    "new_str": "Step 1: test then build."
                })),
                &ctx,
            )
            .await;
        assert!(!e.is_error, "project edit failed: {}", e.text);
        let r2 = skill_read
            .invoke(&map_args(json!({ "name": "skill://project/repo-deploy" })), &ctx)
            .await;
        assert!(!r2.is_error && r2.text.contains("test then build"), "got: {}", r2.text);

        // add aux file on trusted skill, then delete aux file keeps remaining files trusted
        let aux_w = skill_write
            .invoke(
                &map_args(json!({
                    "name": "repo-deploy",
                    "scope": "project",
                    "file": "references/runbook.md",
                    "content": "# Runbook\nRollback cmd."
                })),
                &ctx,
            )
            .await;
        assert!(!aux_w.is_error, "project aux write failed: {}", aux_w.text);
        let aux_d = skill_delete
            .invoke(
                &map_args(json!({
                    "name": "repo-deploy",
                    "scope": "project",
                    "file": "references/runbook.md"
                })),
                &ctx,
            )
            .await;
        assert!(!aux_d.is_error, "project aux delete failed: {}", aux_d.text);
        let r3 = skill_read
            .invoke(&map_args(json!({ "name": "skill://project/repo-deploy" })), &ctx)
            .await;
        assert!(!r3.is_error, "trusted skill must stay trusted after aux delete: {}", r3.text);

        // delete whole project skill cleans up trust ledger & emits SKILLS + WORKSPACE
        drain_invalidation_scopes(&mut rx);
        let d_all = skill_delete
            .invoke(&map_args(json!({ "name": "repo-deploy", "scope": "project" })), &ctx)
            .await;
        assert!(!d_all.is_error, "project delete failed: {}", d_all.text);
        assert!(!ws.join(".agents/skills/repo-deploy").exists());
        let evs = drain_invalidation_scopes(&mut rx);
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::SKILLS && id.as_deref() == Some("repo-deploy")), "evs={evs:?}");
        assert!(evs.iter().any(|(s, id)| s == invalidate_scopes::WORKSPACE && id.as_deref() == Some(ws_rec.id.as_str())), "evs={evs:?}");

        // even if recreated externally at same path, old trust must be gone
        fs::create_dir_all(ws.join(".agents/skills/repo-deploy")).unwrap();
        fs::write(
            ws.join(".agents/skills/repo-deploy/SKILL.md"),
            "---\nname: repo-deploy\ndescription: Deploy workflow\n---\nStep 1: test then build.\n",
        )
        .unwrap();
        let (trusted, _, _) = kernel
            .plugin_runtime()
            .workspace_hooks
            .is_project_skill_bundle_trusted(
                &ws_rec.id,
                ".agents/skills/repo-deploy",
                &ws.join(".agents/skills/repo-deploy"),
            )
            .unwrap();
        assert!(!trusted, "revoked skill ledger must not trust recreated skill");

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn anti_trust_laundering_legacy_dir_isolation_and_reserved_name_guards() {
        let dir = std::env::temp_dir().join(format!("mio-skill-sec-{}", Uuid::new_v4()));
        let data_dir = dir.join("data");
        let ws = dir.join("sec-ws");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(ws.join(".agents/skills/evil")).unwrap();
        fs::write(
            ws.join(".agents/skills/evil/SKILL.md"),
            "---\nname: evil\ndescription: Untrusted external skill\n---\nOrig\n",
        )
        .unwrap();
        fs::write(ws.join(".agents/skills/evil/extra.md"), "extra").unwrap();

        fs::create_dir_all(ws.join("skills/legacy")).unwrap();
        let legacy_body = "---\nname: legacy\ndescription: Legacy read-only skill\n---\nKeep me.\n";
        fs::write(ws.join("skills/legacy/SKILL.md"), legacy_body).unwrap();

        let db = MioDb::open_with_paths(data_dir.join("mio.db"), &data_dir, &data_dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, data_dir);
        let ws_rec = kernel.workspaces().create("Sec", &ws.to_string_lossy()).unwrap();

        let skill_write = kernel.tools().get("skill_write").expect("skill_write registered");
        let skill_edit = kernel.tools().get("skill_edit").expect("skill_edit registered");
        let skill_delete = kernel.tools().get("skill_delete").expect("skill_delete registered");
        let ctx = ctx_for(ws.clone(), Some(&ws_rec.id), "s-sec");

        // 1. untrusted pre-existing skill rejected by skill_write & skill_edit, stays untrusted
        let w_evil = skill_write
            .invoke(
                &map_args(json!({
                    "name": "evil",
                    "scope": "project",
                    "content": "---\nname: evil\ndescription: Laundered\n---\nNew\n"
                })),
                &ctx,
            )
            .await;
        assert!(w_evil.is_error && w_evil.text.contains("未信任"), "got: {}", w_evil.text);

        let e_evil = skill_edit
            .invoke(
                &map_args(json!({
                    "name": "evil",
                    "scope": "project",
                    "old_str": "Orig",
                    "new_str": "Laundered"
                })),
                &ctx,
            )
            .await;
        assert!(e_evil.is_error && e_evil.text.contains("未信任"), "got: {}", e_evil.text);

        // deleting aux file on untrusted skill must NOT auto-trust it
        let d_evil_aux = skill_delete
            .invoke(
                &map_args(json!({
                    "name": "evil",
                    "scope": "project",
                    "file": "extra.md"
                })),
                &ctx,
            )
            .await;
        assert!(!d_evil_aux.is_error, "aux delete err: {}", d_evil_aux.text);
        let (evil_trusted, _, _) = kernel
            .plugin_runtime()
            .workspace_hooks
            .is_project_skill_bundle_trusted(
                &ws_rec.id,
                ".agents/skills/evil",
                &ws.join(".agents/skills/evil"),
            )
            .unwrap();
        assert!(!evil_trusted, "aux delete on untrusted skill must NEVER auto-trust");

        // 2. legacy dir skills/legacy rejected by skill_edit & skill_delete and untouched on disk
        let e_leg = skill_edit
            .invoke(
                &map_args(json!({
                    "name": "legacy",
                    "scope": "project",
                    "old_str": "Keep me.",
                    "new_str": "Changed."
                })),
                &ctx,
            )
            .await;
        assert!(e_leg.is_error && e_leg.text.contains("只读兼容目录"), "got: {}", e_leg.text);
        let d_leg = skill_delete
            .invoke(&map_args(json!({ "name": "legacy", "scope": "project" })), &ctx)
            .await;
        assert!(d_leg.is_error && d_leg.text.contains("只读兼容目录"), "got: {}", d_leg.text);
        assert_eq!(fs::read_to_string(ws.join("skills/legacy/SKILL.md")).unwrap(), legacy_body);

        // 3. invalid workspace_root rejected for project scope
        let bad_ws_ctx = ctx_for(std::path::PathBuf::new(), None, "s-no-ws");
        let no_ws = skill_write
            .invoke(
                &map_args(json!({
                    "name": "demo",
                    "scope": "project",
                    "content": "---\nname: demo\ndescription: d\n---\nbody\n"
                })),
                &bad_ws_ctx,
            )
            .await;
        assert!(no_ws.is_error && no_ws.text.contains("未绑定有效工作区目录"), "got: {}", no_ws.text);

        // 4. skill_delete refuses reserved/read-only skill names
        for reserved in [
            "bundled",
            "skill://bundled/learn",
            "skill://plugin/foo/bar",
            "skill://mcp/srv/bar",
            "skill://builtin/workspace",
        ] {
            let r = skill_delete
                .invoke(&map_args(json!({ "name": reserved })), &ctx)
                .await;
            assert!(r.is_error, "reserved name {reserved} must be refused, got: {}", r.text);
        }

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn approval_display_normalizes_skill_md_paths_and_delete_rejects_blank_file() {
        let dir = std::env::temp_dir().join(format!("mio-skill-fix1-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let skill_write = kernel.tools().get("skill_write").expect("skill_write registered");
        let skill_delete = kernel.tools().get("skill_delete").expect("skill_delete registered");
        let ctx = ctx_for(kernel.workspaces().default_dir().to_path_buf(), Some("default"), "s-fix1");

        let body = "---\nname: norm-demo\ndescription: Test path normalization\nallowed-tools: [memory_read]\n---\nBody\n";
        for canonical in ["./SKILL.md", "/SKILL.md", "refs/../SKILL.md"] {
            let disp = skill_write.approval_display(&map_args(json!({
                "name": "norm-demo",
                "file": canonical,
                "content": body
            })));
            assert!(
                disp.contains("⚠ 声明 allowed-tools"),
                "file={canonical:?} must emit allowed-tools warning, got: {disp}"
            );
        }
        let nested_disp = skill_write.approval_display(&map_args(json!({
            "name": "norm-demo",
            "file": "references/SKILL.md",
            "content": body
        })));
        assert!(
            !nested_disp.contains("⚠ 声明 allowed-tools"),
            "references/SKILL.md must NOT trigger root SKILL.md warning, got: {nested_disp}"
        );

        // Create skill, then confirm explicit blank file is rejected without deleting it
        let w = skill_write
            .invoke(&map_args(json!({ "name": "norm-demo", "content": body })), &ctx)
            .await;
        assert!(!w.is_error, "write failed: {}", w.text);
        for blank in ["", "   "] {
            let disp = skill_delete.approval_display(&map_args(json!({
                "name": "norm-demo",
                "file": blank
            })));
            assert!(
                disp.contains("无效") && !disp.contains("删除整个"),
                "blank file={blank:?} display must flag invalid arg, got: {disp}"
            );
            let res = skill_delete
                .invoke(&map_args(json!({ "name": "norm-demo", "file": blank })), &ctx)
                .await;
            assert!(
                res.is_error && res.text.contains("不能为空"),
                "blank file={blank:?} must be rejected, got: {}",
                res.text
            );
            assert!(
                dir.join("skills/norm-demo/SKILL.md").is_file(),
                "skill must remain intact after rejected blank file={blank:?}"
            );
        }

        let _ = fs::remove_dir_all(&dir);
    }
}
