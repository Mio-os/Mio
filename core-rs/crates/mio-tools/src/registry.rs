use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolDefinitionDto, ToolExecutionMode};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs;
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

/// 工具目录自报家门元数据（供 `/api/v1/tools/catalog` 统一向各端 UI 渲染）。
#[derive(Debug, Clone)]
pub struct ToolCatalogMeta {
    pub group_id: String,
    pub group_title: String,
    pub display_name: String,
    pub always_on: bool,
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

    pub fn err(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: true,
            deliverables: Vec::new(),
            model_images: Vec::new(),
            mcp_app: None,
            required_receipt_id: None,
        }
    }
}

/// 统一异步工具接口。
#[async_trait]
pub trait Tool: Send + Sync {
    fn name(&self) -> &str;
    fn access(&self) -> ToolAccess;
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

    /// 除 `definition().input_schema["properties"]` 之外允许的兼容旧别名键（默认空；供统一未知参数拦截器使用）。
    fn extra_allowed_arg_keys(&self) -> &'static [&'static str] {
        &[]
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult;
}

/// 进程级工具注册表（聚合公共核心工具、平台插头工具、MCP 与插件工具）。
#[derive(Default)]
pub struct ToolRegistry {
    tools: BTreeMap<String, Arc<dyn Tool>>,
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

    pub fn get(&self, name: &str) -> Option<Arc<dyn Tool>> {
        self.tools.get(name).cloned()
    }

    pub fn definitions(&self) -> Vec<ToolDefinition> {
        self.tools.values().map(|t| t.definition()).collect()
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

    /// 常驻勾选组 ∪ 本会话揭示激活集（揭示工具严格按激活先后尾追，保护顶层 tools 的 KV 缓存前缀）。
    pub fn definitions_filtered_with_revealed(
        &self,
        enabled_groups: Option<&[String]>,
        revealed_names: &[String],
        desc_overrides: &HashMap<String, String>,
    ) -> Vec<ToolDefinition> {
        let mut out = Vec::with_capacity(self.tools.len());
        let mut added = BTreeSet::new();
        for tool in self.tools.values() {
            let meta = tool.catalog_meta();
            if let Some(groups) = enabled_groups {
                if !meta.always_on
                    && !groups
                        .iter()
                        .any(|g| g.eq_ignore_ascii_case(&meta.group_id) || g == tool.name())
                {
                    continue;
                }
            }
            let mut def = tool.definition();
            if let Some(custom) = desc_overrides
                .get(&def.name)
                .filter(|s| !s.trim().is_empty())
            {
                def.description = custom.clone();
            }
            added.insert(def.name.clone());
            out.push(def);
        }
        if enabled_groups.is_some() && !revealed_names.is_empty() {
            for name in revealed_names {
                if added.contains(name) {
                    continue;
                }
                if let Some(tool) = self.tools.get(name) {
                    let mut def = tool.definition();
                    if let Some(custom) = desc_overrides
                        .get(&def.name)
                        .filter(|s| !s.trim().is_empty())
                    {
                        def.description = custom.clone();
                    }
                    added.insert(def.name.clone());
                    out.push(def);
                }
            }
        }
        out
    }

    /// 导出动态工具目录（严格对齐 JVM `ToolDefinitionDto` 供跨端 UI 统一渲染分组与 Schema）。
    pub fn catalog(&self, desc_overrides: &HashMap<String, String>) -> Vec<ToolDefinitionDto> {
        let mut out = Vec::with_capacity(self.tools.len());
        for tool in self.tools.values() {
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
        self.tools.keys().cloned().collect()
    }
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
        let map: HashMap<String, String> = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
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
        if description.trim().is_empty() {
            guard.remove(&key);
        } else {
            guard.insert(key.clone(), description.to_string());
        }
        if let Some(ref writer) = self.on_write {
            return writer(&key, description);
        }
        if let Some(ref file_path) = self.file_path {
            if let Some(parent) = file_path.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let json = serde_json::to_string_pretty(&*guard).map_err(|e| e.to_string())?;
            return fs::write(file_path, json).map_err(|e| e.to_string());
        }
        Ok(())
    }
}

fn infer_default_catalog_meta(name: &str) -> ToolCatalogMeta {
    use tool_groups as g;
    // 严格 1:1 对齐 JVM `ToolGroups.kt` 与 `ToolExposure.kt`：25 标准组、全量 `always_on = false`（仅按会话勾选与按需揭示暴露）。
    let (group_id, group_title, display_name) = match name {
        // 1. 搜索与网页（6 组）
        "web_search" => (g::WEB_SEARCH_API, "网络搜索", "联网搜索"),
        "vercel_deepseek_search" => (g::VERCEL_GATEWAY, "Vercel 网关", "Vercel DeepSeek 搜索"),
        "vercel_deepseek_fetch" => (g::VERCEL_GATEWAY, "Vercel 网关", "Vercel DeepSeek 读页"),
        "moegirl_search" => (g::MOEGIRL, "萌娘百科", "搜索萌娘百科"),
        "moegirl_page" => (g::MOEGIRL, "萌娘百科", "读取萌娘条目"),
        "moegirl_sections" => (g::MOEGIRL, "萌娘百科", "提取萌娘段落"),
        "google_search" => (g::GOOGLE, "谷歌搜索", "Google 网页搜索"),
        "google_news" => (g::GOOGLE, "谷歌搜索", "Google 新闻搜索"),
        "google_images" => (g::GOOGLE, "谷歌搜索", "Google 图片搜索"),
        "google_lens" => (g::GOOGLE, "谷歌搜索", "Google 以图搜图"),
        "hanime_search" => (g::HANIME, "Hanime1", "Hanime 搜索"),
        "hanime_details" => (g::HANIME, "Hanime1", "Hanime 详情"),
        "url_content" => (g::WEBGRAB, "网页抓取", "抓取网页正文"),
        // 2. 知识库（1 组）
        "search_knowledge" => (g::KNOWLEDGE, "知识库检索", "检索知识库"),
        // 3. 工作环境（1 组，严格 11 件对齐 JVM）
        "workenv_list_files" => (g::WORKENV, "工作环境", "列出目录"),
        "workenv_read_file" => (g::WORKENV, "工作环境", "读取文件"),
        "workenv_write_file" => (g::WORKENV, "工作环境", "写入文件"),
        "workenv_edit_file" => (g::WORKENV, "工作环境", "编辑文件"),
        "workenv_delete_file" => (g::WORKENV, "工作环境", "删除文件"),
        "workenv_move_file" => (g::WORKENV, "工作环境", "移动文件"),
        "workenv_glob" => (g::WORKENV, "工作环境", "通配符找文件"),
        "workenv_grep" => (g::WORKENV, "工作环境", "全文搜代码"),
        "workenv_apply_patch" => (g::WORKENV, "工作环境", "应用 Diff 补丁"),
        "workenv_shell" => (g::WORKENV, "工作环境", "执行终端命令"),
        "workenv_process" => (g::WORKENV, "工作环境", "管理后台进程"),
        // 4. 图片创作（2 组）
        "generate_image" => (g::IMAGE, "简单生图", "生成图片"),
        "generate_image_advanced" => (g::IMAGE_ADVANCED, "高级生图", "ComfyUI 高级生图"),
        "get_image_task" => (g::IMAGE_ADVANCED, "高级生图", "查询生图任务"),
        // 5. 视频生成（1 组）
        "generate_video" => (g::VIDEO_GENERATION, "视频生成", "生成视频"),
        "get_video_task" => (g::VIDEO_GENERATION, "视频生成", "查询视频任务"),
        // 6. 长期记忆（1 组，严格 4 件对齐 JVM）
        "memory_read" => (g::MEMORY, "长期记忆", "读取记忆"),
        "memory_write" => (g::MEMORY, "长期记忆", "写入记忆"),
        "memory_edit" => (g::MEMORY, "长期记忆", "局部编辑记忆"),
        "memory_delete" => (g::MEMORY, "长期记忆", "删除记忆"),
        // 7. 技能（1 组）
        "skill_list" => (g::SKILL, "技能", "列出可用技能"),
        "skill" => (g::SKILL, "技能", "加载技能指令"),
        // 8. Agent 与任务调度（9 组）
        "agent_run" => (g::AGENT, "子代理", "派遣子代理"),
        "agent_list" => (g::AGENT, "子代理", "列出子代理"),
        "agent_send" => (g::AGENT, "子代理", "向子代理发指令"),
        "agent_interrupt" => (g::AGENT, "子代理", "停止子代理"),
        "code_exec" => (g::AGENT, "子代理", "QuickJS 代码编排执行"),
        "session_search" => (g::SESSION, "会话检索", "检索历史消息与事件"),
        "read_tool_output" => (g::SESSION, "会话检索", "分段回查超长工具输出"),
        "context_manage" => (g::CONTEXT_VIEW, "无损上下文", "操控无损上下文视图"),
        "context_export_file" => (g::CONTEXT_VIEW, "无损上下文", "零重吐导出消息到文件"),
        "job_list" => (g::JOB, "后台作业", "列出后台作业"),
        "job_output" => (g::JOB, "后台作业", "读取后台作业输出"),
        "job_cancel" => (g::JOB, "后台作业", "取消后台作业"),
        "ask_user_question" => (g::INTERACTION, "提问与交付", "向用户提问"),
        "present" => (g::INTERACTION, "提问与交付", "展示文件交付卡"),
        "goal_set" => (g::GOAL, "长期目标", "设定自动续跑目标"),
        "goal_complete" => (g::GOAL, "长期目标", "完成当前目标"),
        "todo_write" => (g::TODO, "任务清单", "更新任务清单"),
        "todo_read" => (g::TODO, "任务清单", "读取任务清单"),
        "schedule_create" => (g::SCHEDULE, "定时唤醒", "创建定时唤醒"),
        "schedule_list" => (g::SCHEDULE, "定时唤醒", "列出定时唤醒"),
        "schedule_update" => (g::SCHEDULE, "定时唤醒", "修改定时唤醒"),
        "schedule_delete" => (g::SCHEDULE, "定时唤醒", "删除定时唤醒"),
        "search_tools" => (g::SEARCH, "工具搜索", "按需搜索并激活工具"),
        // 9. Auto Use（2 组，严格 12 件浏览器 + 18 件设备对齐 JVM）
        "browser_session" => (g::BROWSER, "浏览器操控", "管理浏览器实例"),
        "browser_tabs" => (g::BROWSER, "浏览器操控", "管理标签页"),
        "browser_open" => (g::BROWSER, "浏览器操控", "打开网页标签"),
        "browser_handoff" => (g::BROWSER, "浏览器操控", "移交人工接管"),
        "browser_observe" => (g::BROWSER, "浏览器操控", "观察页面控件"),
        "browser_read" => (g::BROWSER, "浏览器操控", "读取页面正文"),
        "browser_screenshot" => (g::BROWSER, "浏览器操控", "截取页面截图"),
        "browser_wait" => (g::BROWSER, "浏览器操控", "等待页面条件"),
        "browser_act" => (g::BROWSER, "浏览器操控", "语义操控元素"),
        "browser_touch" => (g::BROWSER, "浏览器操控", "坐标触控点击"),
        "browser_eval" => (g::BROWSER, "浏览器操控", "执行页面脚本"),
        "browser_cookies" => (g::BROWSER, "浏览器操控", "读写页面 Cookie"),
        "device_screenshot" => (g::DEVICE, "设备操控", "截取当前屏幕"),
        "device_dump_ui" => (g::DEVICE, "设备操控", "读取窗口控件树"),
        "device_find_element" => (g::DEVICE, "设备操控", "查找界面控件"),
        "device_get_current_app" => (g::DEVICE, "设备操控", "获取前台窗口"),
        "device_tap" => (g::DEVICE, "设备操控", "坐标点击"),
        "device_long_press" => (g::DEVICE, "设备操控", "坐标长按"),
        "device_swipe" => (g::DEVICE, "设备操控", "滚轮或滑动"),
        "device_system_action" => (g::DEVICE, "设备操控", "系统导航与快捷键"),
        "device_click_element" => (g::DEVICE, "设备操控", "点击匹配控件"),
        "device_input_text" => (g::DEVICE, "设备操控", "输入文本"),
        "device_scroll_to_element" => (g::DEVICE, "设备操控", "滚动查找控件"),
        "device_launch_app" => (g::DEVICE, "设备操控", "激活或启动应用"),
        "device_wait_for" => (g::DEVICE, "设备操控", "等待控件或窗口"),
        "device_list_apps" => (g::DEVICE, "设备操控", "列出可见窗口"),
        "device_get_app_info" => (g::DEVICE, "设备操控", "查询进程详情"),
        "device_open_url" => (g::DEVICE, "设备操控", "默认应用打开链接"),
        "device_clipboard_get" => (g::DEVICE, "设备操控", "读取剪贴板"),
        "device_clipboard_set" => (g::DEVICE, "设备操控", "写入剪贴板"),
        "device_read_notifications" => (g::DEVICE, "设备操控", "读取系统通知"),
        "device_read_toast" => (g::DEVICE, "设备操控", "读取 Toast 提示"),
        "device_adb_shell" => (g::DEVICE, "设备操控", "执行 ADB Shell"),
        // 10. 配置管理（1 组，严格 5 件对齐 JVM）
        "config_schema" => (g::APPCONFIG, "应用配置", "查询配置说明书"),
        "config_get" => (g::APPCONFIG, "应用配置", "读取配置详情"),
        "config_create" => (g::APPCONFIG, "应用配置", "创建应用配置"),
        "config_patch" => (g::APPCONFIG, "应用配置", "增量修改配置"),
        "config_delete" => (g::APPCONFIG, "应用配置", "删除配置项"),
        // 兜底按前缀归类
        n if n.starts_with("browser_") => (g::BROWSER, "浏览器操控", n),
        n if n.starts_with("device_") => (g::DEVICE, "设备操控", n),
        n if n.starts_with("mobile_") => (g::DEVICE, "设备操控", n),
        n if n.starts_with("mcp_") => ("mcp", "MCP 扩展", n),
        n => ("other", "扩展工具", n),
    };
    ToolCatalogMeta {
        group_id: group_id.to_string(),
        group_title: group_title.to_string(),
        display_name: display_name.to_string(),
        always_on: false,
        source: "builtin".to_string(),
    }
}

/// 把用户相对路径安全解析到 `workspace_root` 内部，拒绝 `..` 及符号链接逃逸。
pub fn resolve_safe_path(root: &Path, raw: &str) -> Result<PathBuf, String> {
    let trimmed = raw.trim();
    if trimmed.contains('\0') {
        return Err(format!("路径包含非法空字符：{raw}"));
    }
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
    // 符号链接逃逸守卫：若根目录存在，校验目标或其最近已存在祖先规范化后仍位于 canonical_root 内
    if let Ok(canon_root) = std::fs::canonicalize(root) {
        let mut probe = joined.as_path();
        loop {
            if let Ok(canon_probe) = std::fs::canonicalize(probe) {
                if !canon_probe.starts_with(&canon_root) {
                    return Err(format!("符号链接越界，禁止访问工作区外目录：{raw}"));
                }
                break;
            }
            match probe.parent() {
                Some(p) if p != probe => probe = p,
                _ => break,
            }
        }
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
    if args.is_empty() {
        return Ok(());
    }
    let def = tool.definition();
    let Some(props) = def.input_schema.get("properties").and_then(Value::as_object) else {
        return Ok(());
    };
    if def
        .input_schema
        .get("additionalProperties")
        .and_then(Value::as_bool)
        == Some(true)
    {
        return Ok(());
    }
    let extra = tool.extra_allowed_arg_keys();
    let mut unknown: Vec<&str> = args
        .keys()
        .filter(|k| !props.contains_key(k.as_str()) && !extra.contains(&k.as_str()))
        .map(String::as_str)
        .collect();
    if unknown.is_empty() {
        return Ok(());
    }
    unknown.sort_unstable();
    let mut allowed: Vec<&str> = props.keys().map(String::as_str).collect();
    allowed.sort_unstable();
    Err(format!(
        "工具 '{}' 收到未知参数 [{}]。合法参数列表：[{}]。请移除未知字段后重试。",
        tool.name(),
        unknown.join(", "),
        allowed.join(", ")
    ))
}

pub fn arg_bool(args: &Map<String, Value>, key: &str) -> bool {
    args.get(key).and_then(Value::as_bool).unwrap_or(false)
}
