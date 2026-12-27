use crate::descriptors::{infer_default_catalog_meta, ToolExposureTier};
use crate::policy::{resolve_tool_visibility, ToolAccessPolicy, ToolSourceKind, ToolVisibilityCandidate};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolDefinitionDto, ToolExecutionMode};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::path::{Component, Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio_util::sync::CancellationToken;

/// 25 个全平台标准本地工具组 ID（1:1 逐字对齐 JVM `ToolGroups.kt` 与桌面端 `localToolMeta.ts`）。
pub mod tool_groups {
    pub const WEB_SEARCH_API: &str = "web_search_api";
    pub const VERCEL_GATEWAY: &str = "vercel_gateway";
    pub const MOEGIRL: &str = "moegirl";
    pub const GOOGLE: &str = "google";
    pub const HANIME: &str = "hanime";
    pub const WEBGRAB: &str = "webgrab";
    pub const KNOWLEDGE: &str = "knowledge";
    pub const WORKENV: &str = "workenv";
    pub const IMAGE: &str = "image";
    pub const IMAGE_ADVANCED: &str = "image_advanced";
    pub const VIDEO_GENERATION: &str = "video_generation";
    pub const MEMORY: &str = "memory";
    pub const SKILL: &str = "skill";
    pub const AGENT: &str = "agent";
    pub const SESSION: &str = "session";
    pub const CONTEXT_VIEW: &str = "context_view";
    pub const JOB: &str = "job";
    pub const INTERACTION: &str = "interaction";
    pub const GOAL: &str = "goal";
    pub const TODO: &str = "todo";
    pub const SCHEDULE: &str = "schedule";
    pub const SEARCH: &str = "search";
    pub const DEVICE: &str = "device";
    pub const BROWSER: &str = "browser";
    pub const APPCONFIG: &str = "appconfig";
}

/// 工具目录自报家门元数据（供 `/api/v1/tools/catalog` 统一向各端 UI 渲染及 Batch-1 暴露分级）。
#[derive(Debug, Clone)]
pub struct ToolCatalogMeta {
    pub group_id: String,
    pub group_title: String,
    pub display_name: String,
    pub exposure_tier: ToolExposureTier,
    pub source: String,
}

/// 工具调用上下文（按会话、当前工作区根目录、沙箱模式与会话绑定知识库隔离）。
#[derive(Clone)]
pub struct ToolCallContext {
    pub session_id: String,
    pub call_id: String,
    pub workspace_root: PathBuf,
    pub workspace_id: Option<String>,
    pub workenv_id: Option<String>,
    pub sandbox_mode: mio_model::SandboxMode,
    pub sandbox_allow_network: bool,
    pub cancel: CancellationToken,
    pub knowledge_base_id: Option<String>,
    pub privileged_files: Option<Arc<dyn crate::platform::PrivilegedFileBackend>>,
}

impl std::fmt::Debug for ToolCallContext {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("ToolCallContext")
            .field("session_id", &self.session_id)
            .field("call_id", &self.call_id)
            .field("workspace_root", &self.workspace_root)
            .field("workspace_id", &self.workspace_id)
            .field("workenv_id", &self.workenv_id)
            .field("sandbox_mode", &self.sandbox_mode)
            .field("sandbox_allow_network", &self.sandbox_allow_network)
            .field("knowledge_base_id", &self.knowledge_base_id)
            .field("has_privileged_files", &self.privileged_files.is_some())
            .finish()
    }
}

impl Default for ToolCallContext {
    fn default() -> Self {
        Self {
            session_id: String::new(),
            call_id: String::new(),
            workspace_root: PathBuf::new(),
            workspace_id: None,
            workenv_id: None,
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            cancel: CancellationToken::new(),
            knowledge_base_id: None,
            privileged_files: None,
        }
    }
}

/// 单次工具执行产物（可选携带 `deliverables` 交付卡片、`model_images` 视觉回灌、`mcp_app` 交互卡片与 `required_receipt_id` 异步回执 ID）。
#[derive(Debug, Clone)]
pub struct ToolResult {
    pub text: String,
    pub is_error: bool,
    pub deliverables: Vec<(String, String)>,
    pub model_images: Vec<String>,
    pub mcp_app: Option<mio_model::ChatMessagePart>,
    pub required_receipt_id: Option<String>,
    /// 若本次调用已转为后台托管（如 Shell 超时转后台/显式后台/视频或 ComfyUI 异步任务），携带对应 `job_id` 供工具卡标 `BACKGROUNDED` 及终态原地回填。
    pub background_job_id: Option<String>,
}

impl ToolResult {
    pub fn ok(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: false,
            deliverables: Vec::new(),
            model_images: Vec::new(),
            mcp_app: None,
            required_receipt_id: None,
            background_job_id: None,
        }
    }

    pub fn with_deliverable(
        text: impl Into<String>,
        path: impl Into<String>,
        description: impl Into<String>,
    ) -> Self {
        Self {
            text: text.into(),
            is_error: false,
            deliverables: vec![(path.into(), description.into())],
            model_images: Vec::new(),
            mcp_app: None,
            required_receipt_id: None,
            background_job_id: None,
        }
    }

    pub fn with_model_images(mut self, images: Vec<String>) -> Self {
        self.model_images = images;
        self
    }

    pub fn with_mcp_app(mut self, part: mio_model::ChatMessagePart) -> Self {
        self.mcp_app = Some(part);
        self
    }

    pub fn with_required_receipt(mut self, receipt_id: impl Into<String>) -> Self {
        self.required_receipt_id = Some(receipt_id.into());
        self
    }

    pub fn with_background_job(mut self, job_id: impl Into<String>) -> Self {
        self.background_job_id = Some(job_id.into());
        self
    }

    pub fn err(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: true,
            deliverables: Vec::new(),
            model_images: Vec::new(),
            mcp_app: None,
            required_receipt_id: None,
            background_job_id: None,
        }
    }
}

/// 统一异步工具接口。
#[async_trait]
pub trait Tool: Send + Sync {
    fn name(&self) -> &str;
    fn access(&self) -> ToolAccess;
    /// 按入参计算生效权限档位（默认回落 `access()`；读写混合工具应按参数覆写）。
    fn effective_access(&self, _args: &Map<String, Value>) -> ToolAccess {
        self.access()
    }
    fn definition(&self) -> ToolDefinition;

    /// 工具并发执行模式：默认 `Auto`（仅 `ToolAccess::Read` 可并发）；
    /// 有会话状态变更、阻塞交互或页面/设备时序屏障的 `Read` 工具须覆写为 `Exclusive`。
    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Auto
    }

    /// 生效后的并发执行模式（将 `Auto` 按 `access()` 折叠为 `Parallel` 或 `Exclusive`）。
    fn effective_execution_mode(&self) -> ToolExecutionMode {
        self.execution_mode().effective(self.access())
    }

    /// 工具目录元数据：默认按工具名前缀自动归类，各平台/MCP/插件工具可按需覆写。
    fn catalog_meta(&self) -> ToolCatalogMeta {
        infer_default_catalog_meta(self.name())
    }

    /// 审批卡片展示文案（如 shell 命令或待写入路径；默认输出精简参数摘要，避免灌入原始大段 JSON）。
    fn approval_display(&self, args: &Map<String, Value>) -> String {
        crate::approval_format::format_compact_approval_display(self.name(), args)
    }

    /// 可选「本会话记住」模式前缀。
    fn remember_pattern(&self, _args: &Map<String, Value>) -> Option<(String, String)> {
        None
    }

    /// 审批前入参合法性守卫（在 `validate_known_args` 末尾触发，拦截未授权枚举/平台禁用的参数值，
    /// 避免在注定失败的调用上误弹审批卡片或拍摄检查点）。
    fn validate_before_approval(&self, _args: &Map<String, Value>) -> Result<(), String> {
        Ok(())
    }

    /// 除 `definition().input_schema["properties"]` 之外允许的兼容旧别名键（默认空；供统一未知参数拦截器使用）。
    fn extra_allowed_arg_keys(&self) -> &'static [&'static str] {
        &[]
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult;
}

/// 动态工具提供者：每次查询目录或解析工具时按当前配置实时提供工具实例（如联网搜索服务按服务动态注入独立工具）。
pub trait DynamicToolProvider: Send + Sync {
    fn list_tools(&self) -> Vec<Arc<dyn Tool>>;

    fn get_tool(&self, name: &str) -> Option<Arc<dyn Tool>> {
        self.list_tools().into_iter().find(|t| t.name() == name)
    }
}

/// 进程级工具注册表（聚合公共核心工具、动态工具提供者、平台插头工具、MCP 与插件工具）。
#[derive(Default)]
pub struct ToolRegistry {
    tools: BTreeMap<String, Arc<dyn Tool>>,
    dynamic_providers: Vec<Arc<dyn DynamicToolProvider>>,
    privileged_files: Option<Arc<dyn crate::platform::PrivilegedFileBackend>>,
}

impl ToolRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_privileged_files(
        &mut self,
        backend: Option<Arc<dyn crate::platform::PrivilegedFileBackend>>,
    ) {
        self.privileged_files = backend;
    }

    pub fn privileged_files(&self) -> Option<Arc<dyn crate::platform::PrivilegedFileBackend>> {
        self.privileged_files.clone()
    }

    pub fn register(&mut self, tool: Arc<dyn Tool>) {
        self.tools.insert(tool.name().to_string(), tool);
    }

    pub fn register_all(&mut self, tools: impl IntoIterator<Item = Arc<dyn Tool>>) {
        for tool in tools {
            self.register(tool);
        }
    }

    pub fn register_dynamic_provider(&mut self, provider: Arc<dyn DynamicToolProvider>) {
        self.dynamic_providers.push(provider);
    }

    /// 合并静态内置工具与动态提供者工具的有序快照；静态内置工具优先级始终最高，防止动态工具覆盖内置能力。
    fn snapshot_all_tools(&self) -> BTreeMap<String, Arc<dyn Tool>> {
        let mut all = self.tools.clone();
        for provider in &self.dynamic_providers {
            for tool in provider.list_tools() {
                all.entry(tool.name().to_string()).or_insert(tool);
            }
        }
        all
    }

    pub fn get(&self, name: &str) -> Option<Arc<dyn Tool>> {
        if let Some(tool) = self.tools.get(name) {
            return Some(tool.clone());
        }
        for provider in &self.dynamic_providers {
            if let Some(tool) = provider.get_tool(name) {
                return Some(tool);
            }
        }
        None
    }

    pub fn definitions(&self) -> Vec<ToolDefinition> {
        self.snapshot_all_tools()
            .values()
            .map(|t| t.definition())
            .collect()
    }

    /// 按自定义描述覆写与可选工具组白名单生成发往模型的 `ToolDefinition` 列表。
    /// `enabled_groups == None` 表示全量目录（供 `search_tools` 检索）；
    /// `enabled_groups == Some(groups)` 严格对齐 JVM `ToolExposure.kt`：仅命中勾选组或本会话揭示集的工具直入上下文，无硬编码常驻例外。
    pub fn definitions_filtered(
        &self,
        enabled_groups: Option<&[String]>,
        desc_overrides: &HashMap<String, String>,
    ) -> Vec<ToolDefinition> {
        self.definitions_filtered_with_revealed(enabled_groups, &[], desc_overrides)
    }

    /// 常驻勾选组 ∪ 本会话揭示激活集（统一经 `ToolAccessPolicy` + `resolve_tool_visibility` 解析，
    /// 揭示工具严格按激活先后尾追，保护顶层 tools 的 KV 缓存前缀）。
    pub fn definitions_filtered_with_revealed(
        &self,
        enabled_groups: Option<&[String]>,
        revealed_names: &[String],
        desc_overrides: &HashMap<String, String>,
    ) -> Vec<ToolDefinition> {
        let policy = match enabled_groups {
            None => ToolAccessPolicy::allow_all(),
            Some(groups) => {
                ToolAccessPolicy::for_session(groups.to_vec(), revealed_names.to_vec())
                    .with_auto_defer(false)
            }
        };
        let all = self.snapshot_all_tools();
        let metas: Vec<(String, ToolCatalogMeta)> = all
            .values()
            .map(|t| (t.name().to_string(), t.catalog_meta()))
            .collect();
        let candidates: Vec<ToolVisibilityCandidate<'_>> = metas
            .iter()
            .map(|(name, meta)| ToolVisibilityCandidate {
                name: name.as_str(),
                group_id: meta.group_id.as_str(),
                source: ToolSourceKind::from_catalog_source(&meta.source),
                tier: meta.exposure_tier,
            })
            .collect();
        let plan = resolve_tool_visibility(&candidates, &policy);
        plan.exposed_names
            .iter()
            .filter_map(|name| {
                let tool = all.get(name)?;
                Some(apply_desc_override(tool.definition(), desc_overrides))
            })
            .collect()
    }

    /// 按工具名获取应用自定义描述覆写后的 `ToolDefinition`。
    pub fn definition_with_override(
        &self,
        name: &str,
        desc_overrides: &HashMap<String, String>,
    ) -> Option<ToolDefinition> {
        let tool = self.get(name)?;
        Some(apply_desc_override(tool.definition(), desc_overrides))
    }

    /// 导出当前注册表所有工具的 `(name, ToolCatalogMeta)` 列表（供内核层与 MCP/插件合并计算 Batch-1 可见性）。
    pub fn catalog_metas(&self) -> Vec<(String, ToolCatalogMeta)> {
        self.snapshot_all_tools()
            .values()
            .map(|t| (t.name().to_string(), t.catalog_meta()))
            .collect()
    }

    /// 导出动态工具目录（严格对齐 JVM `ToolDefinitionDto` 供跨端 UI 统一渲染分组与 Schema）。
    pub fn catalog(&self, desc_overrides: &HashMap<String, String>) -> Vec<ToolDefinitionDto> {
        let all = self.snapshot_all_tools();
        let mut out = Vec::with_capacity(all.len());
        for tool in all.values() {
            let meta = tool.catalog_meta();
            let def = tool.definition();
            let description = desc_overrides
                .get(&def.name)
                .filter(|s| !s.trim().is_empty())
                .cloned()
                .unwrap_or(def.description);
            let input_schema = def
                .input_schema
                .as_object()
                .cloned()
                .unwrap_or_default();
            let access = tool.access();
            let source = match meta.source.trim().to_ascii_uppercase().as_str() {
                "MCP" => "MCP",
                "PLUGIN" => "PLUGIN",
                _ => "LOCAL",
            }
            .to_string();
            let approval = match access {
                ToolAccess::Shell | ToolAccess::Native | ToolAccess::AlwaysAsk => "ASK",
                _ => "ALLOW",
            }
            .to_string();
            let requires_interaction_host = def.name == "ask_user_question";
            out.push(ToolDefinitionDto {
                name: def.name,
                description,
                input_schema,
                source,
                group: meta.group_id,
                approval,
                access,
                execution_mode: tool.execution_mode().as_str().to_string(),
                timeout_ms: None,
                mcp_ui: None,
                requires_interaction_host,
                hidden_from_model_catalog: false,
            });
        }
        out
    }

    pub fn names(&self) -> BTreeSet<String> {
        self.snapshot_all_tools().into_keys().collect()
    }
}

fn apply_desc_override(
    mut def: ToolDefinition,
    desc_overrides: &HashMap<String, String>,
) -> ToolDefinition {
    if let Some(custom) = desc_overrides
        .get(&def.name)
        .filter(|s| !s.trim().is_empty())
    {
        def.description = custom.clone();
    }
    def
}

/// 持久化工具描述自定义覆写仓库（优先落盘 `mio.db` `server_setting`，兼容旧 `<data_dir>/tool_descriptions.json`）。
type ToolDescPersistFn = Arc<dyn Fn(&str, &str) -> Result<(), String> + Send + Sync>;

#[derive(Clone)]
pub struct ToolDescriptionStore {
    file_path: Option<PathBuf>,
    on_write: Option<ToolDescPersistFn>,
    overrides: Arc<Mutex<HashMap<String, String>>>,
}

impl ToolDescriptionStore {
    pub fn open(file_path: impl Into<PathBuf>) -> Self {
        let file_path = file_path.into();
        let map: HashMap<String, String> =
            crate::workspace::read_json_bounded(&file_path).unwrap_or_default();
        Self {
            file_path: Some(file_path),
            on_write: None,
            overrides: Arc::new(Mutex::new(map)),
        }
    }

    pub fn open_with_backend(
        initial: HashMap<String, String>,
        on_write: ToolDescPersistFn,
    ) -> Self {
        Self {
            file_path: None,
            on_write: Some(on_write),
            overrides: Arc::new(Mutex::new(initial)),
        }
    }

    pub fn all(&self) -> HashMap<String, String> {
        self.overrides
            .lock()
            .expect("tool desc lock poisoned")
            .clone()
    }

    pub fn set(&self, tool_name: &str, description: &str) -> Result<(), String> {
        let key = tool_name.trim().to_string();
        if key.is_empty() {
            return Err("工具名不能为空。".to_string());
        }
        let mut guard = self.overrides.lock().expect("tool desc lock poisoned");
        let prev = guard.get(&key).cloned();
        if description.trim().is_empty() {
            guard.remove(&key);
        } else {
            guard.insert(key.clone(), description.to_string());
        }
        let persist_res = if let Some(ref writer) = self.on_write {
            writer(&key, description)
        } else if let Some(ref file_path) = self.file_path {
            serde_json::to_string_pretty(&*guard)
                .map_err(|e| e.to_string())
                .and_then(|json| crate::workspace::atomic_write_bytes(file_path, json.as_bytes()))
        } else {
            Ok(())
        };
        if persist_res.is_err() {
            match prev {
                Some(old) => {
                    guard.insert(key, old);
                }
                None => {
                    guard.remove(&key);
                }
            }
        }
        persist_res
    }
}

/// 校验 `joined` 及其最近已存在祖先位于 `canon_root` 内部，并拦截指向工作区外或悬空的符号链接。
fn verify_contained_under_root(joined: &Path, canon_root: &Path, raw: &str) -> Result<(), String> {
    let mut probe = joined;
    loop {
        let Ok(meta) = std::fs::symlink_metadata(probe) else {
            match probe.parent() {
                Some(p) if p != probe => {
                    probe = p;
                    continue;
                }
                _ => return Ok(()),
            }
        };
        let canon_probe = match std::fs::canonicalize(probe) {
            Ok(p) => p,
            Err(_) if meta.file_type().is_symlink() => {
                return Err(format!("禁止通过悬空或不可解析的符号链接访问路径：{raw}"));
            }
            Err(e) => {
                return Err(format!("路径规范化失败，已拒绝访问（{raw}）：{e}"));
            }
        };
        if !mio_model::path_starts_with_os(&canon_probe, canon_root) {
            return Err(format!("符号链接越界，禁止访问工作区外目录：{raw}"));
        }
        return Ok(());
    }
}

/// 把用户相对路径安全解析到 `workspace_root` 内部，拒绝 `..` 及符号链接逃逸。
pub fn resolve_safe_path(root: &Path, raw: &str) -> Result<PathBuf, String> {
    let trimmed = raw.trim();
    if trimmed.contains('\0') {
        return Err(format!("路径包含非法空字符：{raw}"));
    }
    let canon_root = if root.as_os_str().is_empty() {
        None
    } else {
        match std::fs::symlink_metadata(root) {
            Ok(_) => Some(std::fs::canonicalize(root).map_err(|e| {
                format!(
                    "工作区根目录无法规范化，已拒绝访问（{}）：{e}",
                    root.display()
                )
            })?),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => None,
            Err(e) => {
                return Err(format!(
                    "无法检查工作区根目录（{}）：{e}",
                    root.display()
                ));
            }
        }
    };
    if trimmed.is_empty() || trimmed == "." || trimmed == "/" {
        return Ok(root.to_path_buf());
    }
    let rel = trimmed.trim_start_matches('/').trim_start_matches('\\');
    let candidate = Path::new(rel);
    let mut normalized = PathBuf::new();
    for comp in candidate.components() {
        match comp {
            Component::Normal(part) => normalized.push(part),
            Component::CurDir => {}
            Component::ParentDir => {
                if !normalized.pop() {
                    return Err(format!("路径越界，禁止访问工作区外目录：{raw}"));
                }
            }
            Component::RootDir | Component::Prefix(_) => {
                return Err(format!("请使用相对工作区的路径：{raw}"));
            }
        }
    }
    let joined = root.join(normalized);
    if let Some(canon_root) = canon_root {
        verify_contained_under_root(&joined, &canon_root, raw)?;
    }
    Ok(joined)
}

pub fn arg_str<'a>(args: &'a Map<String, Value>, key: &str) -> Option<&'a str> {
    args.get(key)
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
}

pub fn arg_raw_str<'a>(args: &'a Map<String, Value>, key: &str) -> Option<&'a str> {
    args.get(key).and_then(Value::as_str)
}

pub fn arg_usize(args: &Map<String, Value>, key: &str) -> Option<usize> {
    args.get(key)
        .and_then(Value::as_u64)
        .and_then(|v| usize::try_from(v).ok())
}

/// 解析可选正整数参数：`null`、省略、`0`、负数或非整数一律视同 `None`，
/// 防止模型把“不启用该可选项”填成 `0` 后被 `.clamp(1, MAX)` 误夹为 `1`。
pub fn opt_positive_usize(args: &Map<String, Value>, key: &str) -> Option<usize> {
    arg_usize(args, key).filter(|&v| v > 0)
}

/// 解析可选正 `u64` 参数：`null`、省略、`0`、负数或非整数一律视同 `None`。
pub fn opt_positive_u64(args: &Map<String, Value>, key: &str) -> Option<u64> {
    args.get(key).and_then(Value::as_u64).filter(|&v| v > 0)
}

/// 解析可选正有限 `f64` 参数：`null`、省略、`<= 0.0`、`NaN`、`Inf` 一律视同 `None`。
pub fn opt_positive_f64(args: &Map<String, Value>, key: &str) -> Option<f64> {
    args.get(key)
        .and_then(Value::as_f64)
        .filter(|&v| v.is_finite() && v > 0.0)
}

/// 单一入口未知参数闸门（脏入参四件套第 ④ 条）：
/// 凡工具声明了 `input_schema.properties` 对象，一律拒收未在 `properties` 或 `extra_allowed_arg_keys` 中的幻觉字段，
/// 并返回合法参数清单供模型立刻自纠。
pub fn validate_known_args(tool: &dyn Tool, args: &Map<String, Value>) -> Result<(), String> {
    if !args.is_empty() {
        let def = tool.definition();
        if let Some(props) = def.input_schema.get("properties").and_then(Value::as_object) {
            let allow_extra = def
                .input_schema
                .get("additionalProperties")
                .and_then(Value::as_bool)
                == Some(true);
            if !allow_extra {
                let extra = tool.extra_allowed_arg_keys();
                let mut unknown: Vec<&str> = args
                    .keys()
                    .filter(|k| !props.contains_key(k.as_str()) && !extra.contains(&k.as_str()))
                    .map(String::as_str)
                    .collect();
                if !unknown.is_empty() {
                    unknown.sort_unstable();
                    let mut allowed: Vec<&str> = props.keys().map(String::as_str).collect();
                    allowed.sort_unstable();
                    return Err(format!(
                        "工具 '{}' 收到未知参数 [{}]。合法参数列表：[{}]。请移除未知字段后重试。",
                        tool.name(),
                        unknown.join(", "),
                        allowed.join(", ")
                    ));
                }
            }
        }
    }
    tool.validate_before_approval(args)
}

pub fn arg_bool(args: &Map<String, Value>, key: &str) -> bool {
    args.get(key).and_then(Value::as_bool).unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn create_test_dir_link(link: &Path, target: &Path) -> bool {
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(target, link).is_ok()
        }
        #[cfg(windows)]
        {
            if std::os::windows::fs::symlink_dir(target, link).is_ok() {
                return true;
            }
            // 无管理员/开发者模式时使用无需提权的 NTFS Junction（同样受符号链接/重解析点逃逸检验）
            std::process::Command::new("cmd")
                .args([
                    "/C",
                    "mklink",
                    "/J",
                    &link.to_string_lossy(),
                    &target.to_string_lossy(),
                ])
                .output()
                .map(|o| o.status.success())
                .unwrap_or(false)
        }
    }

    #[test]
    fn resolve_safe_path_blocks_dangling_and_outside_symlinks_and_allows_valid_paths() {
        let base = std::env::temp_dir().join(format!("mio-safe-path-{}", uuid::Uuid::new_v4()));
        let ws = base.join("ws");
        let outside = base.join("outside");
        std::fs::create_dir_all(ws.join("src")).unwrap();
        std::fs::create_dir_all(&outside).unwrap();
        std::fs::write(ws.join("src/ok.txt"), "ok").unwrap();

        // 正例：工作区内已存在文件与新建嵌套路径均合法
        assert!(resolve_safe_path(&ws, "src/ok.txt").is_ok());
        assert!(resolve_safe_path(&ws, "src/nested/new_file.txt").is_ok());

        // 正例：指向工作区内部的目录链接合法
        let in_ws_link = ws.join("in_ws_link");
        assert!(
            create_test_dir_link(&in_ws_link, &ws.join("src")),
            "failed to create in-workspace test link"
        );
        assert!(resolve_safe_path(&ws, "in_ws_link/ok.txt").is_ok());

        // 反例 1：指向工作区外部已存在目录的链接必须拦截
        let out_link = ws.join("escape_link");
        assert!(
            create_test_dir_link(&out_link, &outside),
            "failed to create outside test link"
        );
        assert!(
            resolve_safe_path(&ws, "escape_link").is_err(),
            "symlink/junction pointing outside workspace must be rejected"
        );
        assert!(
            resolve_safe_path(&ws, "escape_link/new_pwn.txt").is_err(),
            "new file under outside symlink/junction must be rejected"
        );

        // 反例 2：删除外部目标使其变成悬空链接，仍必须 Fail-Closed 拦截（阻断 P0-1 悬空链接逃逸）
        std::fs::remove_dir_all(&outside).unwrap();
        assert!(
            resolve_safe_path(&ws, "escape_link").is_err(),
            "dangling symlink/junction must be rejected"
        );
        assert!(
            resolve_safe_path(&ws, "escape_link/sub/pwn.txt").is_err(),
            "nested path beneath dangling symlink/junction must be rejected"
        );

        // 反例 3：工作区根目录自身为悬空链接时必须 Fail-Closed 拒绝
        assert!(
            resolve_safe_path(&out_link, "anything.txt").is_err(),
            "dangling workspace root must fail closed"
        );

        // 反例 4（POSIX 或具备符号链接权限的 Windows）：悬空文件符号链接同样被拦截
        #[cfg(unix)]
        {
            let dangling_file = ws.join("dangling_file");
            std::os::unix::fs::symlink(base.join("never_created.txt"), &dangling_file).unwrap();
            assert!(
                resolve_safe_path(&ws, "dangling_file").is_err(),
                "dangling file symlink must be rejected"
            );
        }
        #[cfg(windows)]
        {
            let dangling_file = ws.join("dangling_file");
            if std::os::windows::fs::symlink_file(base.join("never_created.txt"), &dangling_file)
                .is_ok()
            {
                assert!(
                    resolve_safe_path(&ws, "dangling_file").is_err(),
                    "dangling file symlink must be rejected"
                );
            }
        }

        let _ = std::fs::remove_dir(&in_ws_link);
        let _ = std::fs::remove_dir(&out_link);
        let _ = std::fs::remove_dir_all(&base);
    }
}
