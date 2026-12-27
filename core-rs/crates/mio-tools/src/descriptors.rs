//! 声明式工具与工具组元数据唯一真相源：
//! 收口所有内置工具的分组、显示名、`ToolExposureTier`（Entry / Core / Deferred）、
//! 外层超时档位、工作区写变更标记（Shadow-Git 快照触发）与失效广播域（Invalidate Scopes），
//! 消除分散在 `registry.rs`、`checkpoint.rs`、`tool_exec.rs`、`ext_tools.rs` 与 `unified_skills.rs` 中的多份平行表。

use crate::registry::{tool_groups as g, ToolCatalogMeta};
use mio_model::invalidate_scopes;

/// 工具渐进式暴露层级（Batch 1 自动延迟暴露判定单源）：
/// - `Entry`：技能/检索入口工具（`skill`、`skill_list`、`search_tools`），已授权时永不延迟；
/// - `Core`：高频核心操作（工作区基础读写搜索终端 + todo），已授权时首轮直接暴露；
/// - `Deferred`：重型/长尾工具组及外部 MCP/插件工具；当会话已授权工具总数超过阈值（默认 15）且存在入口工具时自动延迟至 `<available_skills>`，按需揭示尾追入 `tools[]` 保护 KV-Cache。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ToolExposureTier {
    Entry,
    Core,
    #[default]
    Deferred,
}

impl ToolExposureTier {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Entry => "ENTRY",
            Self::Core => "CORE",
            Self::Deferred => "DEFERRED",
        }
    }
}

/// 工具运行占用档位（权威契约见 `docs/tools/execution-semantics.md`）：
/// - `ForegroundParallel`：前台可并发短平快只读工具；
/// - `ForegroundExclusive`：前台独占串行屏障工具（写/审批/状态变更/宿主机唯一界面）；
/// - `BackgroundCapable`：可转后台异步托管的长耗时工具（释放前台占用并通过回执回传）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ToolOccupancy {
    ForegroundParallel,
    #[default]
    ForegroundExclusive,
    BackgroundCapable,
}

/// 前台独占工具的互斥资源槽（同槽工具绝不并发冲突）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ToolResourceLock {
    #[default]
    None,
    WorkspaceWrite,
    Browser,
    Device,
    SessionState,
}

/// 工具外层兜底超时档位（替代分散硬编码；已彻底清除历史幽灵 `"job_wait"`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ToolTimeoutClass {
    /// 默认外层兜底超时（120s）。
    #[default]
    Default,
    /// 显式长等待/终端/生成工具（330s）。
    LongWait,
    /// 由自身生命周期管理，豁免外层硬截断（`agent_run`）。
    Exempt,
}

/// 标准本地工具组声明式描述符（25 组单源）。
#[derive(Debug, Clone, Copy)]
pub struct ToolGroupDescriptor {
    pub id: &'static str,
    pub title: &'static str,
    pub summary: &'static str,
}

/// 单个内置工具的声明式全量描述符。
#[derive(Debug, Clone, Copy)]
pub struct ToolDescriptor {
    pub name: &'static str,
    pub group_id: &'static str,
    pub display_name: &'static str,
    pub exposure_tier: ToolExposureTier,
    pub timeout: ToolTimeoutClass,
    pub mutates_workspace: bool,
    pub invalidate_scopes: &'static [&'static str],
}

const NO_SCOPES: &[&str] = &[];
const MEMORY_SCOPES: &[&str] = &[invalidate_scopes::MEMORY];
const WORKENV_SCOPES: &[&str] = &[invalidate_scopes::WORKENV, invalidate_scopes::WORKSPACE];
const MEDIA_SCOPES: &[&str] = &[invalidate_scopes::MEDIA];
const SKILLS_SCOPES: &[&str] = &[invalidate_scopes::SKILLS];

pub const TOOL_GROUPS: &[ToolGroupDescriptor] = &[
    ToolGroupDescriptor { id: g::WEB_SEARCH_API, title: "网络搜索", summary: "通用联网搜索接口" },
    ToolGroupDescriptor { id: g::VERCEL_GATEWAY, title: "Vercel 网关", summary: "Vercel 网关高速搜索与网页读取" },
    ToolGroupDescriptor { id: g::MOEGIRL, title: "萌娘百科", summary: "萌娘百科条目检索与章节读取" },
    ToolGroupDescriptor { id: g::GOOGLE, title: "谷歌搜索", summary: "Google 网页、新闻、图片与以图搜图" },
    ToolGroupDescriptor { id: g::HANIME, title: "Hanime1", summary: "Hanime1 番剧检索与详情读取" },
    ToolGroupDescriptor { id: g::WEBGRAB, title: "网页抓取", summary: "任意 URL 网页正文抓取与 Markdown 转换" },
    ToolGroupDescriptor { id: g::KNOWLEDGE, title: "知识库检索", summary: "本地知识库混合检索（BM25 + 向量）" },
    ToolGroupDescriptor { id: g::WORKENV, title: "工作环境", summary: "工作区文件读写、Diff 补丁、全文检索、Shell 命令与后台进程管理" },
    ToolGroupDescriptor { id: g::IMAGE, title: "简单生图", summary: "快速文生图 / 垫图创作" },
    ToolGroupDescriptor { id: g::IMAGE_ADVANCED, title: "高级生图", summary: "ComfyUI 高级图片生成与任务轮询" },
    ToolGroupDescriptor { id: g::VIDEO_GENERATION, title: "视频生成", summary: "视频生成与异步任务轮询" },
    ToolGroupDescriptor { id: g::MEMORY, title: "长期记忆", summary: "跨会话长期记忆读写与精准编辑" },
    ToolGroupDescriptor { id: g::SKILL, title: "技能", summary: "渐进式技能目录浏览与按需加载" },
    ToolGroupDescriptor { id: g::AGENT, title: "子代理", summary: "子代理派发（支持独立 Git Worktree 隔离）、列表、插话、中止与 QuickJS Code Mode 代码编排执行" },
    ToolGroupDescriptor { id: g::SESSION, title: "会话检索", summary: "历史消息/事件检索与超长工具输出分段回看" },
    ToolGroupDescriptor { id: g::CONTEXT_VIEW, title: "无损上下文", summary: "无损上下文视图裁剪与零重吐导出文件" },
    ToolGroupDescriptor { id: g::JOB, title: "后台作业", summary: "后台长任务列表、日志读取与取消" },
    ToolGroupDescriptor { id: g::INTERACTION, title: "提问与交付", summary: "向用户结构化提问与展示交付卡片" },
    ToolGroupDescriptor { id: g::GOAL, title: "长期目标", summary: "长期自主续跑目标设定与完结" },
    ToolGroupDescriptor { id: g::TODO, title: "任务清单", summary: "会话级任务清单读写跟踪" },
    ToolGroupDescriptor { id: g::SCHEDULE, title: "定时唤醒", summary: "定时唤醒与自动化任务增删改查" },
    ToolGroupDescriptor { id: g::SEARCH, title: "工具搜索", summary: "按需搜索并激活未展开工具" },
    ToolGroupDescriptor { id: g::BROWSER, title: "浏览器操控", summary: "真实浏览器页面自动化（桌面 CDP / 移动 WebView）与人工接管" },
    ToolGroupDescriptor { id: g::DEVICE, title: "设备操控", summary: "本机界面控件树、截图、交互操作与剪贴板设备操控" },
    ToolGroupDescriptor { id: g::APPCONFIG, title: "应用配置", summary: "Mio 应用配置模型自省与增量修改" },
];

const fn td(
    name: &'static str,
    group_id: &'static str,
    display_name: &'static str,
    exposure_tier: ToolExposureTier,
    timeout: ToolTimeoutClass,
    mutates_workspace: bool,
    invalidate_scopes: &'static [&'static str],
) -> ToolDescriptor {
    ToolDescriptor {
        name,
        group_id,
        display_name,
        exposure_tier,
        timeout,
        mutates_workspace,
        invalidate_scopes,
    }
}

const E: ToolExposureTier = ToolExposureTier::Entry;
const C: ToolExposureTier = ToolExposureTier::Core;
const D: ToolExposureTier = ToolExposureTier::Deferred;
const T_DEF: ToolTimeoutClass = ToolTimeoutClass::Default;
const T_LONG: ToolTimeoutClass = ToolTimeoutClass::LongWait;
const T_EXEMPT: ToolTimeoutClass = ToolTimeoutClass::Exempt;

pub const TOOL_DESCRIPTORS: &[ToolDescriptor] = &[
    // 1. 搜索与网页（6 组；其中 `web_search_api` 按用户已配置并启用的联网搜索服务由 `WebSearchToolProvider` 动态注册独立工具）
    td("vercel_deepseek_search", g::VERCEL_GATEWAY, "Vercel DeepSeek 搜索", D, T_DEF, false, NO_SCOPES),
    td("vercel_deepseek_fetch", g::VERCEL_GATEWAY, "Vercel DeepSeek 读页", D, T_DEF, false, NO_SCOPES),
    td("moegirl_search", g::MOEGIRL, "搜索萌娘百科", D, T_DEF, false, NO_SCOPES),
    td("moegirl_page", g::MOEGIRL, "读取萌娘条目", D, T_DEF, false, NO_SCOPES),
    td("moegirl_sections", g::MOEGIRL, "提取萌娘段落", D, T_DEF, false, NO_SCOPES),
    td("google_search", g::GOOGLE, "Google 网页搜索", D, T_DEF, false, NO_SCOPES),
    td("google_news", g::GOOGLE, "Google 新闻搜索", D, T_DEF, false, NO_SCOPES),
    td("google_images", g::GOOGLE, "Google 图片搜索", D, T_DEF, false, NO_SCOPES),
    td("google_lens", g::GOOGLE, "Google 以图搜图", D, T_DEF, false, NO_SCOPES),
    td("hanime_search", g::HANIME, "Hanime 搜索", D, T_DEF, false, NO_SCOPES),
    td("hanime_details", g::HANIME, "Hanime 详情", D, T_DEF, false, NO_SCOPES),
    td("url_content", g::WEBGRAB, "抓取网页正文", D, T_DEF, false, NO_SCOPES),
    // 2. 知识库（1 组）
    td("search_knowledge", g::KNOWLEDGE, "检索知识库", D, T_DEF, false, NO_SCOPES),
    // 3. 工作环境（1 组，11 件；高频 7 件为 Core，其余 4 件为 Deferred）
    td("workenv_list_files", g::WORKENV, "列出目录", C, T_DEF, false, NO_SCOPES),
    td("workenv_read_file", g::WORKENV, "读取文件", C, T_DEF, false, NO_SCOPES),
    td("workenv_write_file", g::WORKENV, "写入文件", C, T_DEF, true, WORKENV_SCOPES),
    td("workenv_edit_file", g::WORKENV, "编辑文件", C, T_DEF, true, WORKENV_SCOPES),
    td("workenv_delete_file", g::WORKENV, "删除文件", D, T_DEF, true, WORKENV_SCOPES),
    td("workenv_move_file", g::WORKENV, "移动文件", D, T_DEF, true, WORKENV_SCOPES),
    td("workenv_glob", g::WORKENV, "通配符找文件", C, T_DEF, false, NO_SCOPES),
    td("workenv_grep", g::WORKENV, "全文搜代码", C, T_DEF, false, NO_SCOPES),
    td("workenv_apply_patch", g::WORKENV, "应用 Diff 补丁", D, T_DEF, true, WORKENV_SCOPES),
    td("workenv_shell", g::WORKENV, "执行终端命令", C, T_LONG, true, WORKENV_SCOPES),
    td("workenv_process", g::WORKENV, "管理后台进程", D, T_LONG, false, NO_SCOPES),
    // 4. 图片创作（2 组）
    td("generate_image", g::IMAGE, "生成图片", D, T_LONG, false, MEDIA_SCOPES),
    td("generate_image_advanced", g::IMAGE_ADVANCED, "ComfyUI 高级生图", D, T_LONG, false, MEDIA_SCOPES),
    td("get_image_task", g::IMAGE_ADVANCED, "查询生图任务", D, T_DEF, false, NO_SCOPES),
    // 5. 视频生成（1 组）
    td("generate_video", g::VIDEO_GENERATION, "生成视频", D, T_LONG, false, MEDIA_SCOPES),
    td("get_video_task", g::VIDEO_GENERATION, "查询视频任务", D, T_DEF, false, NO_SCOPES),
    // 6. 长期记忆（1 组，4 件）
    td("memory_read", g::MEMORY, "读取记忆", D, T_DEF, false, NO_SCOPES),
    td("memory_write", g::MEMORY, "写入记忆", D, T_DEF, false, MEMORY_SCOPES),
    td("memory_edit", g::MEMORY, "局部编辑记忆", D, T_DEF, false, MEMORY_SCOPES),
    td("memory_delete", g::MEMORY, "删除记忆", D, T_DEF, false, MEMORY_SCOPES),
    // 7. 技能（1 组；读入口永不延迟，写三件套按需延迟）
    td("skill_list", g::SKILL, "列出可用技能", E, T_DEF, false, NO_SCOPES),
    td("skill", g::SKILL, "加载技能指令", E, T_DEF, false, NO_SCOPES),
    td("skill_write", g::SKILL, "写入技能文件", D, T_DEF, true, SKILLS_SCOPES),
    td("skill_edit", g::SKILL, "局部编辑技能", D, T_DEF, true, SKILLS_SCOPES),
    td("skill_delete", g::SKILL, "删除技能", D, T_DEF, true, SKILLS_SCOPES),
    // 8. Agent 与任务调度（9 组）
    td("agent_run", g::AGENT, "派遣子代理", D, T_EXEMPT, false, NO_SCOPES),
    td("agent_list", g::AGENT, "列出子代理", D, T_DEF, false, NO_SCOPES),
    td("agent_send", g::AGENT, "向子代理发指令", D, T_DEF, false, NO_SCOPES),
    td("agent_interrupt", g::AGENT, "停止子代理", D, T_DEF, false, NO_SCOPES),
    td("code_exec", g::AGENT, "QuickJS 代码编排执行", D, T_DEF, false, NO_SCOPES),
    td("session_search", g::SESSION, "检索历史消息与事件", D, T_DEF, false, NO_SCOPES),
    td("read_tool_output", g::SESSION, "分段回查超长工具输出", D, T_DEF, false, NO_SCOPES),
    td("context_manage", g::CONTEXT_VIEW, "操控无损上下文视图", D, T_DEF, false, NO_SCOPES),
    td("context_export_file", g::CONTEXT_VIEW, "零重吐导出消息到文件", D, T_DEF, true, WORKENV_SCOPES),
    td("job_list", g::JOB, "列出后台作业", D, T_DEF, false, NO_SCOPES),
    td("job_output", g::JOB, "读取后台作业输出", D, T_DEF, false, NO_SCOPES),
    td("job_cancel", g::JOB, "取消后台作业", D, T_DEF, false, NO_SCOPES),
    td("ask_user_question", g::INTERACTION, "向用户提问", D, T_DEF, false, NO_SCOPES),
    td("present", g::INTERACTION, "展示文件交付卡", D, T_DEF, false, NO_SCOPES),
    td("goal_set", g::GOAL, "设定自动续跑目标", D, T_DEF, false, NO_SCOPES),
    td("goal_complete", g::GOAL, "完成当前目标", D, T_DEF, false, NO_SCOPES),
    td("todo_write", g::TODO, "更新任务清单", C, T_DEF, false, NO_SCOPES),
    td("todo_read", g::TODO, "读取任务清单", C, T_DEF, false, NO_SCOPES),
    td("schedule_create", g::SCHEDULE, "创建定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_list", g::SCHEDULE, "列出定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_update", g::SCHEDULE, "修改定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_delete", g::SCHEDULE, "删除定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("search_tools", g::SEARCH, "按需搜索并激活工具", E, T_DEF, false, NO_SCOPES),
    // 9. Auto Use（12 件浏览器 + 21 件设备）
    td("browser_session", g::BROWSER, "管理浏览器实例", D, T_DEF, false, NO_SCOPES),
    td("browser_tabs", g::BROWSER, "管理标签页", D, T_DEF, false, NO_SCOPES),
    td("browser_open", g::BROWSER, "打开网页标签", D, T_DEF, false, NO_SCOPES),
    td("browser_handoff", g::BROWSER, "移交人工接管", D, T_DEF, false, NO_SCOPES),
    td("browser_observe", g::BROWSER, "观察页面控件", D, T_DEF, false, NO_SCOPES),
    td("browser_read", g::BROWSER, "读取页面正文", D, T_DEF, false, NO_SCOPES),
    td("browser_screenshot", g::BROWSER, "截取页面截图", D, T_DEF, false, NO_SCOPES),
    td("browser_wait", g::BROWSER, "等待页面条件", D, T_LONG, false, NO_SCOPES),
    td("browser_act", g::BROWSER, "语义操控元素", D, T_DEF, false, NO_SCOPES),
    td("browser_touch", g::BROWSER, "坐标触控点击", D, T_DEF, false, NO_SCOPES),
    td("browser_eval", g::BROWSER, "执行页面脚本", D, T_DEF, false, NO_SCOPES),
    td("browser_cookies", g::BROWSER, "读写页面 Cookie", D, T_DEF, false, NO_SCOPES),
    td("device_screenshot", g::DEVICE, "截取当前屏幕", D, T_DEF, false, NO_SCOPES),
    td("device_dump_ui", g::DEVICE, "读取窗口控件树", D, T_DEF, false, NO_SCOPES),
    td("device_find_element", g::DEVICE, "查找界面控件", D, T_DEF, false, NO_SCOPES),
    td("device_get_current_app", g::DEVICE, "获取前台窗口", D, T_DEF, false, NO_SCOPES),
    td("device_tap", g::DEVICE, "坐标点击", D, T_DEF, false, NO_SCOPES),
    td("device_long_press", g::DEVICE, "坐标长按", D, T_DEF, false, NO_SCOPES),
    td("device_swipe", g::DEVICE, "滚轮或滑动", D, T_DEF, false, NO_SCOPES),
    td("device_system_action", g::DEVICE, "系统导航与快捷键", D, T_DEF, false, NO_SCOPES),
    td("device_click_element", g::DEVICE, "点击匹配控件", D, T_DEF, false, NO_SCOPES),
    td("device_input_text", g::DEVICE, "输入文本", D, T_DEF, false, NO_SCOPES),
    td("device_scroll_to_element", g::DEVICE, "滚动查找控件", D, T_DEF, false, NO_SCOPES),
    td("device_launch_app", g::DEVICE, "激活或启动应用", D, T_DEF, false, NO_SCOPES),
    td("device_wait_for", g::DEVICE, "等待控件或窗口", D, T_DEF, false, NO_SCOPES),
    td("device_list_apps", g::DEVICE, "列出可见窗口", D, T_DEF, false, NO_SCOPES),
    td("device_get_app_info", g::DEVICE, "查询进程详情", D, T_DEF, false, NO_SCOPES),
    td("device_open_url", g::DEVICE, "默认应用打开链接", D, T_DEF, false, NO_SCOPES),
    td("device_clipboard_get", g::DEVICE, "读取剪贴板", D, T_DEF, false, NO_SCOPES),
    td("device_clipboard_set", g::DEVICE, "写入剪贴板", D, T_DEF, false, NO_SCOPES),
    td("device_read_notifications", g::DEVICE, "读取系统通知", D, T_DEF, false, NO_SCOPES),
    td("device_read_toast", g::DEVICE, "读取 Toast 提示", D, T_DEF, false, NO_SCOPES),
    td("device_adb_shell", g::DEVICE, "执行 ADB Shell", D, T_DEF, false, NO_SCOPES),
    // 10. 配置管理（1 组，5 件）
    td("config_schema", g::APPCONFIG, "查询配置说明书", D, T_DEF, false, NO_SCOPES),
    td("config_get", g::APPCONFIG, "读取配置详情", D, T_DEF, false, NO_SCOPES),
    td("config_create", g::APPCONFIG, "创建应用配置", D, T_DEF, false, NO_SCOPES),
    td("config_patch", g::APPCONFIG, "增量修改配置", D, T_DEF, false, NO_SCOPES),
    td("config_delete", g::APPCONFIG, "删除配置项", D, T_DEF, false, NO_SCOPES),
];

pub fn descriptor_for_tool(name: &str) -> Option<&'static ToolDescriptor> {
    TOOL_DESCRIPTORS.iter().find(|d| d.name == name)
}

pub fn group_descriptor(group_id: &str) -> Option<&'static ToolGroupDescriptor> {
    TOOL_GROUPS
        .iter()
        .find(|grp| grp.id.eq_ignore_ascii_case(group_id))
}

pub fn builtin_group_summary(group_id: &str) -> &'static str {
    group_descriptor(group_id)
        .map(|grp| grp.summary)
        .unwrap_or("Mio 内置工具能力组")
}

pub fn is_workspace_mutating_tool(tool_name: &str) -> bool {
    descriptor_for_tool(tool_name).is_some_and(|d| d.mutates_workspace)
}

pub fn tool_invalidate_scopes(tool_name: &str) -> &'static [&'static str] {
    descriptor_for_tool(tool_name)
        .map(|d| d.invalidate_scopes)
        .unwrap_or(NO_SCOPES)
}

pub fn tool_timeout_class(tool_name: &str) -> ToolTimeoutClass {
    descriptor_for_tool(tool_name)
        .map(|d| d.timeout)
        .unwrap_or(ToolTimeoutClass::Default)
}

const BACKGROUND_CAPABLE_TOOLS: &[&str] = &[
    "workenv_shell",
    "agent_run",
    "generate_video",
    "generate_image_advanced",
];

const EXTRA_EXCLUSIVE_TOOLS: &[&str] = &[
    "read_tool_output",
    "code_exec",
    "workenv_process",
    "job_cancel",
    "agent_send",
    "agent_interrupt",
];

/// 声明式推导工具的前台/后台运行占用档位（单一真相源，替代散落 `if` 分支）。
pub fn tool_occupancy(tool_name: &str) -> ToolOccupancy {
    let Some(desc) = descriptor_for_tool(tool_name) else {
        return ToolOccupancy::ForegroundExclusive;
    };
    if BACKGROUND_CAPABLE_TOOLS.contains(&desc.name) {
        return ToolOccupancy::BackgroundCapable;
    }
    if desc.mutates_workspace || !desc.invalidate_scopes.is_empty() {
        return ToolOccupancy::ForegroundExclusive;
    }
    match desc.group_id {
        g::BROWSER | g::DEVICE | g::INTERACTION | g::APPCONFIG | g::SEARCH | g::SKILL | g::CONTEXT_VIEW | g::GOAL | g::SCHEDULE | g::TODO => {
            ToolOccupancy::ForegroundExclusive
        }
        _ if EXTRA_EXCLUSIVE_TOOLS.contains(&desc.name) => ToolOccupancy::ForegroundExclusive,
        _ => ToolOccupancy::ForegroundParallel,
    }
}

/// 声明式推导工具的互斥资源槽（同槽工具串行执行防竞态）。
pub fn tool_resource_lock(tool_name: &str) -> ToolResourceLock {
    let Some(desc) = descriptor_for_tool(tool_name) else {
        if tool_name.starts_with("browser_") {
            return ToolResourceLock::Browser;
        }
        if tool_name.starts_with("device_") || tool_name.starts_with("mobile_") {
            return ToolResourceLock::Device;
        }
        return ToolResourceLock::None;
    };
    if desc.mutates_workspace {
        return ToolResourceLock::WorkspaceWrite;
    }
    match desc.group_id {
        g::BROWSER => ToolResourceLock::Browser,
        g::DEVICE => ToolResourceLock::Device,
        g::SEARCH | g::SKILL | g::CONTEXT_VIEW | g::TODO | g::GOAL | g::APPCONFIG => {
            ToolResourceLock::SessionState
        }
        _ => ToolResourceLock::None,
    }
}

pub fn infer_default_catalog_meta(name: &str) -> ToolCatalogMeta {
    if let Some(desc) = descriptor_for_tool(name) {
        let group_title = group_descriptor(desc.group_id)
            .map(|grp| grp.title)
            .unwrap_or("扩展工具");
        return ToolCatalogMeta {
            group_id: desc.group_id.to_string(),
            group_title: group_title.to_string(),
            display_name: desc.display_name.to_string(),
            exposure_tier: desc.exposure_tier,
            source: "builtin".to_string(),
        };
    }
    let (group_id, group_title) = if name.starts_with("browser_") {
        (g::BROWSER, "浏览器操控")
    } else if name.starts_with("device_") || name.starts_with("mobile_") {
        (g::DEVICE, "设备操控")
    } else if name.starts_with("mcp_") {
        ("mcp", "MCP 扩展")
    } else {
        ("other", "扩展工具")
    };
    ToolCatalogMeta {
        group_id: group_id.to_string(),
        group_title: group_title.to_string(),
        display_name: name.to_string(),
        exposure_tier: ToolExposureTier::Deferred,
        source: "builtin".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeSet;

    #[test]
    fn descriptors_have_unique_names_valid_groups_and_no_phantom_job_wait() {
        let mut names = BTreeSet::new();
        for d in TOOL_DESCRIPTORS {
            assert!(names.insert(d.name), "duplicate tool descriptor: {}", d.name);
            assert!(
                group_descriptor(d.group_id).is_some(),
                "tool {} references unknown group {}",
                d.name,
                d.group_id
            );
        }
        assert_eq!(TOOL_GROUPS.len(), 25);
        // 反例：幽灵工具 job_wait 已彻底清除，落回 Default 超时
        assert!(descriptor_for_tool("job_wait").is_none());
        assert_eq!(tool_timeout_class("job_wait"), ToolTimeoutClass::Default);
        // 正例：真实长等待与豁免工具精确声明
        assert_eq!(tool_timeout_class("agent_run"), ToolTimeoutClass::Exempt);
        assert_eq!(tool_timeout_class("workenv_shell"), ToolTimeoutClass::LongWait);
        assert_eq!(tool_timeout_class("workenv_process"), ToolTimeoutClass::LongWait);
        assert_eq!(tool_timeout_class("browser_wait"), ToolTimeoutClass::LongWait);
        assert_eq!(tool_timeout_class("generate_video"), ToolTimeoutClass::LongWait);
    }

    #[test]
    fn exposure_tiers_and_mutation_metadata_match_contract() {
        for entry in ["skill", "skill_list", "search_tools"] {
            assert_eq!(
                descriptor_for_tool(entry).unwrap().exposure_tier,
                ToolExposureTier::Entry
            );
        }
        for core in [
            "workenv_list_files",
            "workenv_read_file",
            "workenv_write_file",
            "workenv_edit_file",
            "workenv_glob",
            "workenv_grep",
            "workenv_shell",
            "todo_write",
            "todo_read",
        ] {
            assert_eq!(
                descriptor_for_tool(core).unwrap().exposure_tier,
                ToolExposureTier::Core,
                "{core} should be Core"
            );
        }
        for deferred in ["browser_open", "device_adb_shell", "config_patch", "workenv_apply_patch"] {
            assert_eq!(
                descriptor_for_tool(deferred).unwrap().exposure_tier,
                ToolExposureTier::Deferred
            );
        }
        assert!(is_workspace_mutating_tool("workenv_write_file"));
        assert!(is_workspace_mutating_tool("workenv_shell"));
        assert!(is_workspace_mutating_tool("context_export_file"));
        assert!(!is_workspace_mutating_tool("workenv_read_file"));
        assert_eq!(tool_invalidate_scopes("memory_write"), &[invalidate_scopes::MEMORY]);
        assert_eq!(
            tool_invalidate_scopes("workenv_edit_file"),
            &[invalidate_scopes::WORKENV, invalidate_scopes::WORKSPACE]
        );
        assert_eq!(
            tool_invalidate_scopes("context_export_file"),
            &[invalidate_scopes::WORKENV, invalidate_scopes::WORKSPACE]
        );
        assert_eq!(
            tool_invalidate_scopes("workenv_shell"),
            &[invalidate_scopes::WORKENV, invalidate_scopes::WORKSPACE]
        );
        assert_eq!(tool_invalidate_scopes("generate_image"), &[invalidate_scopes::MEDIA]);
        assert!(tool_invalidate_scopes("workenv_read_file").is_empty());
        // 占用档位与互斥资源槽单源契约校验（确保硬编码名单零幽灵工具名）
        for name in BACKGROUND_CAPABLE_TOOLS.iter().chain(EXTRA_EXCLUSIVE_TOOLS.iter()) {
            assert!(
                descriptor_for_tool(name).is_some(),
                "tool_occupancy hardcoded tool `{name}` missing from TOOL_DESCRIPTORS"
            );
        }
        assert_eq!(tool_occupancy("workenv_read_file"), ToolOccupancy::ForegroundParallel);
        assert_eq!(tool_occupancy("workenv_write_file"), ToolOccupancy::ForegroundExclusive);
        assert_eq!(tool_occupancy("agent_interrupt"), ToolOccupancy::ForegroundExclusive);
        assert_eq!(tool_occupancy("workenv_shell"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("agent_run"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("generate_video"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("generate_image_advanced"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_resource_lock("workenv_write_file"), ToolResourceLock::WorkspaceWrite);
        assert_eq!(tool_resource_lock("context_export_file"), ToolResourceLock::WorkspaceWrite);
        assert_eq!(tool_resource_lock("browser_open"), ToolResourceLock::Browser);
        assert_eq!(tool_resource_lock("device_tap"), ToolResourceLock::Device);
        assert_eq!(tool_resource_lock("workenv_read_file"), ToolResourceLock::None);
        for sw in ["skill_write", "skill_edit", "skill_delete"] {
            let d = descriptor_for_tool(sw).expect("skill write descriptor must exist");
            assert_eq!(d.group_id, g::SKILL);
            assert_eq!(d.exposure_tier, ToolExposureTier::Deferred);
            assert_eq!(d.invalidate_scopes, &[invalidate_scopes::SKILLS]);
            assert!(is_workspace_mutating_tool(sw));
            assert_eq!(tool_occupancy(sw), ToolOccupancy::ForegroundExclusive);
            assert_eq!(tool_resource_lock(sw), ToolResourceLock::WorkspaceWrite);
        }
    }
}
