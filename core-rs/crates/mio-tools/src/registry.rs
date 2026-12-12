use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolDefinitionDto};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio_util::sync::CancellationToken;

/// 工具目录自报家门元数据（供 `/api/v1/tools/catalog` 统一向各端 UI 渲染）。
#[derive(Debug, Clone)]
pub struct ToolCatalogMeta {
    pub group_id: String,
    pub group_title: String,
    pub display_name: String,
    pub always_on: bool,
    pub source: String,
}

/// 工具调用上下文（按会话、当前工作区根目录与会话绑定知识库隔离）。
#[derive(Debug, Clone)]
pub struct ToolCallContext {
    pub session_id: String,
    pub call_id: String,
    pub workspace_root: PathBuf,
    pub cancel: CancellationToken,
    pub knowledge_base_id: Option<String>,
}

/// 单次工具执行产物。
#[derive(Debug, Clone)]
pub struct ToolResult {
    pub text: String,
    pub is_error: bool,
}

impl ToolResult {
    pub fn ok(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: false,
        }
    }

    pub fn err(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: true,
        }
    }
}

/// 统一异步工具接口。
#[async_trait]
pub trait Tool: Send + Sync {
    fn name(&self) -> &str;
    fn access(&self) -> ToolAccess;
    fn definition(&self) -> ToolDefinition;

    /// 工具目录元数据：默认按工具名前缀自动归类，各平台/MCP/插件工具可按需覆写。
    fn catalog_meta(&self) -> ToolCatalogMeta {
        infer_default_catalog_meta(self.name())
    }

    /// 审批卡片展示文案（如 shell 命令或待写入路径）。
    fn approval_display(&self, args: &Map<String, Value>) -> String {
        format!(
            "{} {}",
            self.name(),
            serde_json::to_string(args).unwrap_or_default()
        )
    }

    /// 可选「本会话记住」模式前缀。
    fn remember_pattern(&self, _args: &Map<String, Value>) -> Option<(String, String)> {
        None
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult;
}

/// 进程级工具注册表（聚合公共核心工具、平台插头工具、MCP 与插件工具）。
#[derive(Default)]
pub struct ToolRegistry {
    tools: BTreeMap<String, Arc<dyn Tool>>,
}

impl ToolRegistry {
    pub fn new() -> Self {
        Self::default()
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
    /// `enabled_groups == Some(groups)` 表示按会话勾选过滤：仅常驻核心工具 + 命中 `groups` 的工具直入上下文（空切片 = 仅常驻工具）。
    pub fn definitions_filtered(
        &self,
        enabled_groups: Option<&[String]>,
        desc_overrides: &HashMap<String, String>,
    ) -> Vec<ToolDefinition> {
        let mut out = Vec::with_capacity(self.tools.len());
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
            out.push(def);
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
            let requires_interaction_host = def.name == "ask_user" || def.name == "ask_user_question";
            out.push(ToolDefinitionDto {
                name: def.name,
                description,
                input_schema,
                source,
                group: meta.group_id,
                approval,
                access,
                execution_mode: "AUTO".to_string(),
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

/// 持久化工具描述自定义覆写仓库（`<data_dir>/tool_descriptions.json`）。
#[derive(Clone)]
pub struct ToolDescriptionStore {
    file_path: PathBuf,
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
            file_path,
            overrides: Arc::new(Mutex::new(map)),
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
            guard.insert(key, description.to_string());
        }
        if let Some(parent) = self.file_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let json = serde_json::to_string_pretty(&*guard).map_err(|e| e.to_string())?;
        fs::write(&self.file_path, json).map_err(|e| e.to_string())
    }
}

fn infer_default_catalog_meta(name: &str) -> ToolCatalogMeta {
    let (group_id, group_title, display_name, always_on) = match name {
        "workenv_list_files" => ("workenv", "工作区文件", "列出目录", true),
        "workenv_read_file" => ("workenv", "工作区文件", "读取文件", true),
        "workenv_write_file" => ("workenv", "工作区文件", "写入文件", true),
        "workenv_edit_file" => ("workenv", "工作区文件", "编辑文件", true),
        "workenv_delete_file" => ("workenv", "工作区文件", "删除文件", true),
        "workenv_move_file" => ("workenv", "工作区文件", "移动文件", true),
        "workenv_glob" => ("workenv", "工作区文件", "通配符找文件", true),
        "workenv_grep" => ("workenv", "工作区文件", "全文搜代码", true),
        "workenv_apply_patch" => ("workenv", "工作区文件", "应用 Diff 补丁", true),
        "workenv_git" => ("workenv", "工作区文件", "Git 版本操作", false),
        "workenv_shell" => ("terminal", "终端命令", "执行终端命令", true),
        "workenv_process" => ("terminal", "终端命令", "管理后台进程", true),
        "todo_write" => ("session", "会话协作", "更新待办清单", true),
        "ask_user" => ("session", "会话协作", "向用户提问", true),
        "search_knowledge" => ("knowledge", "知识库", "检索知识库", false),
        "memory_list" => ("memory", "记忆管理", "列出记忆", false),
        "memory_read" => ("memory", "记忆管理", "读取记忆", false),
        "memory_write" => ("memory", "记忆管理", "写入记忆", false),
        "memory_replace" => ("memory", "记忆管理", "局部改写记忆", false),
        "memory_append" => ("memory", "记忆管理", "追加记忆", false),
        "memory_delete" => ("memory", "记忆管理", "删除记忆", false),
        "web_search" => ("web", "联网与网页", "联网搜索", false),
        "web_grab" => ("web", "联网与网页", "抓取网页正文", false),
        "search_tools" => ("core", "工具发现", "按需搜索工具", true),
        "appconfig_list" => ("appconfig", "应用配置", "列出应用配置", false),
        "appconfig_get" => ("appconfig", "应用配置", "读取配置详情", false),
        "appconfig_upsert" => ("appconfig", "应用配置", "写入应用配置", false),
        "appconfig_patch_config" => ("appconfig", "应用配置", "修改运行参数", false),
        "appconfig_delete" => ("appconfig", "应用配置", "删除配置项", false),
        "generate_image" => ("creation", "多模态创作", "生成图片", false),
        "generate_image_advanced" => ("creation", "多模态创作", "ComfyUI 高级生图", false),
        "get_image_task" => ("creation", "多模态创作", "查询创作任务", false),
        "read_image" => ("creation", "多模态创作", "查看图片元信息", false),
        "browser_open" => ("browser", "浏览器操控", "打开网页标签", false),
        "browser_navigate" => ("browser", "浏览器操控", "页面跳转", false),
        "browser_snapshot" => ("browser", "浏览器操控", "提取页面快照", false),
        "browser_click" => ("browser", "浏览器操控", "点击页面元素", false),
        "browser_type" => ("browser", "浏览器操控", "输入表单文本", false),
        "browser_scroll" => ("browser", "浏览器操控", "滚动页面", false),
        "browser_eval" => ("browser", "浏览器操控", "执行页面脚本", false),
        "browser_screenshot" => ("browser", "浏览器操控", "截取页面截图", false),
        "browser_tabs" => ("browser", "浏览器操控", "查看所有标签页", false),
        "browser_back" => ("browser", "浏览器操控", "后退上一页", false),
        "browser_close" => ("browser", "浏览器操控", "关闭标签页", false),
        "browser_wait" => ("browser", "浏览器操控", "等待页面加载", false),
        "device_screenshot" => ("device", "设备操控", "截取当前屏幕", false),
        "device_dump_ui" => ("device", "设备操控", "读取窗口控件树", false),
        "device_find_element" => ("device", "设备操控", "查找界面控件", false),
        "device_get_current_app" => ("device", "设备操控", "获取前台窗口", false),
        "device_tap" => ("device", "设备操控", "坐标点击", false),
        "device_long_press" => ("device", "设备操控", "坐标长按", false),
        "device_swipe" => ("device", "设备操控", "滚轮或滑动", false),
        "device_system_action" => ("device", "设备操控", "系统导航与快捷键", false),
        "device_click_element" => ("device", "设备操控", "点击匹配控件", false),
        "device_input_text" => ("device", "设备操控", "输入文本", false),
        "device_scroll_to_element" => ("device", "设备操控", "滚动查找控件", false),
        "device_launch_app" => ("device", "设备操控", "激活或启动应用", false),
        "device_wait_for" => ("device", "设备操控", "等待控件或窗口", false),
        "device_list_apps" => ("device", "设备操控", "列出可见窗口", false),
        "device_get_app_info" => ("device", "设备操控", "查询进程详情", false),
        "device_open_url" => ("device", "设备操控", "默认应用打开链接", false),
        "device_clipboard_get" => ("device", "设备操控", "读取剪贴板", false),
        "device_clipboard_set" => ("device", "设备操控", "写入剪贴板", false),
        n if n.starts_with("browser_") => ("browser", "浏览器操控", n, false),
        n if n.starts_with("device_") => ("device", "设备操控", n, false),
        n if n.starts_with("mobile_") => ("mobile", "手机操控", n, false),
        n if n.starts_with("mcp_") => ("mcp", "MCP 扩展", n, false),
        n => ("other", "扩展工具", n, false),
    };
    ToolCatalogMeta {
        group_id: group_id.to_string(),
        group_title: group_title.to_string(),
        display_name: display_name.to_string(),
        always_on,
        source: "builtin".to_string(),
    }
}

/// 把用户相对路径安全解析到 `workspace_root` 内部，拒绝 `..` 路径逃逸。
pub fn resolve_safe_path(root: &Path, raw: &str) -> Result<PathBuf, String> {
    let trimmed = raw.trim();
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
    Ok(root.join(normalized))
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

pub fn arg_bool(args: &Map<String, Value>, key: &str) -> bool {
    args.get(key).and_then(Value::as_bool).unwrap_or(false)
}
