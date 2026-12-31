//! 声明式工具与工具组元数据唯一真相源：
//! 收口所有内置工具的分组、显示名、`ToolExposureTier`（Entry / Core / Deferred）、
//! 外层超时档位、工作区写变更标记（Shadow-Git 快照触发）与失效广播域（Invalidate Scopes），
//! 消除分散在 `registry.rs`、`checkpoint.rs`、`tool_exec.rs`、`ext_tools.rs` 与 `unified_skills.rs` 中的多份平行表。

use crate::registry::{tool_groups as g, ToolCatalogMeta};
use mio_model::invalidate_scopes;

/// 工具渐进式暴露层级（Batch 1 自动延迟暴露判定单源）：
/// - `Entry`：技能/检索入口工具（`skill_read`、`skill_list`、`tool_search`），已授权时永不延迟；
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

/// 标准本地工具组声明式描述符（20 组单源）。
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
const WORKSPACE_SCOPES: &[&str] = &[invalidate_scopes::WORKSPACE];
const MEDIA_SCOPES: &[&str] = &[invalidate_scopes::MEDIA];
const SKILLS_SCOPES: &[&str] = &[invalidate_scopes::SKILLS];

pub const TOOL_GROUPS: &[ToolGroupDescriptor] = &[
    ToolGroupDescriptor { id: g::WEB_SEARCH, title: "网络搜索", summary: "通用联网搜索接口" },
    ToolGroupDescriptor { id: g::GOOGLE, title: "谷歌搜索", summary: "Google 网页、新闻、图片与以图搜图" },
    ToolGroupDescriptor { id: g::WEB_FETCH, title: "网页抓取", summary: "任意 URL 网页正文抓取与 Markdown 转换" },
    ToolGroupDescriptor { id: g::KNOWLEDGE, title: "知识库检索", summary: "本地知识库混合检索（BM25 + 向量）" },
    ToolGroupDescriptor { id: g::WORKSPACE, title: "文件与终端", summary: "工作区文件读写、Diff 补丁、全文检索与 Shell 终端命令" },
    ToolGroupDescriptor { id: g::MEDIA, title: "图像与视频", summary: "文生图、ComfyUI 高级绘图与异步视频生成" },
    ToolGroupDescriptor { id: g::MEMORY, title: "长期记忆", summary: "跨会话长期记忆读写与精准编辑" },
    ToolGroupDescriptor { id: g::SKILL, title: "技能", summary: "渐进式技能目录浏览、按需加载与技能维护" },
    ToolGroupDescriptor { id: g::AGENT, title: "子代理", summary: "子代理派发（支持独立 Git Worktree 隔离）、列表、插话、中止与 QuickJS Code Mode 代码编排执行" },
    ToolGroupDescriptor { id: g::SESSION, title: "会话检索", summary: "历史消息/事件检索与超长工具输出分段回看" },
    ToolGroupDescriptor { id: g::CONTEXT, title: "无损上下文", summary: "无损上下文视图裁剪与零重吐导出文件" },
    ToolGroupDescriptor { id: g::JOB, title: "后台作业", summary: "后台长任务列表、日志/媒体轮询读取、stdin 输入与取消" },
    ToolGroupDescriptor { id: g::INTERACTION, title: "提问与交付", summary: "向用户结构化提问与展示交付卡片" },
    ToolGroupDescriptor { id: g::GOAL, title: "长期目标", summary: "长期自主续跑目标设定与完结" },
    ToolGroupDescriptor { id: g::TODO, title: "任务清单", summary: "会话级任务清单读写跟踪" },
    ToolGroupDescriptor { id: g::SCHEDULE, title: "定时唤醒", summary: "定时唤醒与自动化任务增删改查" },
    ToolGroupDescriptor { id: g::TOOL_SEARCH, title: "工具搜索", summary: "按需搜索并激活未展开工具" },
    ToolGroupDescriptor { id: g::BROWSER, title: "浏览器操控", summary: "真实浏览器页面自动化（桌面 CDP / 移动 WebView）与人工接管" },
    ToolGroupDescriptor { id: g::DEVICE, title: "设备操控", summary: "本机界面观察、截图、语义操控、触控、等待、应用与剪贴板操控" },
    ToolGroupDescriptor { id: g::CONFIG, title: "应用配置", summary: "Mio 应用配置模型自省与增量修改" },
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
    // 1. 搜索与网页（3 组；`web_search` 由 `WebSearchToolProvider` 按用户配置动态注册）
    td("google_search", g::GOOGLE, "Google 网页搜索", D, T_DEF, false, NO_SCOPES),
    td("google_news", g::GOOGLE, "Google 新闻搜索", D, T_DEF, false, NO_SCOPES),
    td("google_images", g::GOOGLE, "Google 图片搜索", D, T_DEF, false, NO_SCOPES),
    td("google_lens", g::GOOGLE, "Google 以图搜图", D, T_DEF, false, NO_SCOPES),
    td("web_fetch", g::WEB_FETCH, "抓取网页正文", D, T_DEF, false, NO_SCOPES),
    // 2. 知识库（1 组）
    td("knowledge_search", g::KNOWLEDGE, "检索知识库", D, T_DEF, false, NO_SCOPES),
    // 3. 文件与终端（1 组，10 件；高频 7 件为 Core，其余 3 件为 Deferred）
    td("list_files", g::WORKSPACE, "列出目录", C, T_DEF, false, NO_SCOPES),
    td("read_file", g::WORKSPACE, "读取文件", C, T_DEF, false, NO_SCOPES),
    td("write_file", g::WORKSPACE, "写入文件", C, T_DEF, true, WORKSPACE_SCOPES),
    td("edit_file", g::WORKSPACE, "编辑文件", C, T_DEF, true, WORKSPACE_SCOPES),
    td("glob", g::WORKSPACE, "通配符找文件", C, T_DEF, false, NO_SCOPES),
    td("grep", g::WORKSPACE, "全文搜代码", C, T_DEF, false, NO_SCOPES),
    td("shell", g::WORKSPACE, "执行终端命令", C, T_LONG, true, WORKSPACE_SCOPES),
    td("delete_file", g::WORKSPACE, "删除文件", D, T_DEF, true, WORKSPACE_SCOPES),
    td("move_file", g::WORKSPACE, "移动文件", D, T_DEF, true, WORKSPACE_SCOPES),
    td("apply_patch", g::WORKSPACE, "应用 Diff 补丁", D, T_DEF, true, WORKSPACE_SCOPES),
    // 4. 图像与视频（1 组，3 件）
    td("media_generate_image", g::MEDIA, "生成图片", D, T_LONG, false, MEDIA_SCOPES),
    td("media_generate_image_advanced", g::MEDIA, "ComfyUI 高级生图", D, T_LONG, false, MEDIA_SCOPES),
    td("media_generate_video", g::MEDIA, "生成视频", D, T_LONG, false, MEDIA_SCOPES),
    // 5. 长期记忆（1 组，4 件）
    td("memory_read", g::MEMORY, "读取记忆", D, T_DEF, false, NO_SCOPES),
    td("memory_write", g::MEMORY, "写入记忆", D, T_DEF, false, MEMORY_SCOPES),
    td("memory_edit", g::MEMORY, "局部编辑记忆", D, T_DEF, false, MEMORY_SCOPES),
    td("memory_delete", g::MEMORY, "删除记忆", D, T_DEF, false, MEMORY_SCOPES),
    // 6. 技能（1 组，5 件；读入口永不延迟，写三件套按需延迟）
    td("skill_list", g::SKILL, "列出可用技能", E, T_DEF, false, NO_SCOPES),
    td("skill_read", g::SKILL, "加载技能指令", E, T_DEF, false, NO_SCOPES),
    td("skill_write", g::SKILL, "写入技能文件", D, T_DEF, true, SKILLS_SCOPES),
    td("skill_edit", g::SKILL, "局部编辑技能", D, T_DEF, true, SKILLS_SCOPES),
    td("skill_delete", g::SKILL, "删除技能", D, T_DEF, true, SKILLS_SCOPES),
    // 7. Agent 与任务调度（9 组）
    td("agent_run", g::AGENT, "派遣子代理", D, T_EXEMPT, false, NO_SCOPES),
    td("agent_list", g::AGENT, "列出子代理", D, T_DEF, false, NO_SCOPES),
    td("agent_send", g::AGENT, "向子代理发指令", D, T_DEF, false, NO_SCOPES),
    td("agent_interrupt", g::AGENT, "停止子代理", D, T_DEF, false, NO_SCOPES),
    td("code_exec", g::AGENT, "QuickJS 代码编排执行", D, T_DEF, false, NO_SCOPES),
    td("session_search", g::SESSION, "检索历史消息与事件", D, T_DEF, false, NO_SCOPES),
    td("session_read_output", g::SESSION, "分段回查超长工具输出", D, T_DEF, false, NO_SCOPES),
    td("context_manage", g::CONTEXT, "操控无损上下文视图", D, T_DEF, false, NO_SCOPES),
    td("context_export_file", g::CONTEXT, "零重吐导出消息到文件", D, T_DEF, true, WORKSPACE_SCOPES),
    td("job_list", g::JOB, "列出后台作业", D, T_DEF, false, NO_SCOPES),
    td("job_output", g::JOB, "读取后台作业输出", D, T_DEF, false, NO_SCOPES),
    td("job_input", g::JOB, "向后台作业发送输入", D, T_DEF, false, NO_SCOPES),
    td("job_cancel", g::JOB, "取消后台作业", D, T_DEF, false, NO_SCOPES),
    td("ask_user", g::INTERACTION, "向用户提问", D, T_DEF, false, NO_SCOPES),
    td("present_file", g::INTERACTION, "展示文件交付卡", D, T_DEF, false, NO_SCOPES),
    td("goal_set", g::GOAL, "设定自动续跑目标", D, T_DEF, false, NO_SCOPES),
    td("goal_complete", g::GOAL, "完成当前目标", D, T_DEF, false, NO_SCOPES),
    td("todo_write", g::TODO, "更新任务清单", C, T_DEF, false, NO_SCOPES),
    td("todo_read", g::TODO, "读取任务清单", C, T_DEF, false, NO_SCOPES),
    td("schedule_create", g::SCHEDULE, "创建定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_list", g::SCHEDULE, "列出定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_update", g::SCHEDULE, "修改定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("schedule_delete", g::SCHEDULE, "删除定时唤醒", D, T_DEF, false, NO_SCOPES),
    td("tool_search", g::TOOL_SEARCH, "按需搜索并激活工具", E, T_DEF, false, NO_SCOPES),
    // 8. Auto Use（12 件浏览器 + 7 件设备）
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
    td("device_observe", g::DEVICE, "观察设备界面与通知", D, T_DEF, false, NO_SCOPES),
    td("device_screenshot", g::DEVICE, "截取当前屏幕", D, T_DEF, false, NO_SCOPES),
    td("device_act", g::DEVICE, "语义操控控件与系统键", D, T_DEF, false, NO_SCOPES),
    td("device_touch", g::DEVICE, "坐标触控与滑动", D, T_DEF, false, NO_SCOPES),
    td("device_wait", g::DEVICE, "等待控件或窗口", D, T_DEF, false, NO_SCOPES),
    td("device_apps", g::DEVICE, "查询或启动应用与链接", D, T_DEF, false, NO_SCOPES),
    td("device_clipboard", g::DEVICE, "读写系统剪贴板", D, T_DEF, false, NO_SCOPES),
    // 9. 配置管理（1 组，5 件）
    td("config_schema", g::CONFIG, "查询配置说明书", D, T_DEF, false, NO_SCOPES),
    td("config_get", g::CONFIG, "读取配置详情", D, T_DEF, false, NO_SCOPES),
    td("config_create", g::CONFIG, "创建应用配置", D, T_DEF, false, NO_SCOPES),
    td("config_patch", g::CONFIG, "增量修改配置", D, T_DEF, false, NO_SCOPES),
    td("config_delete", g::CONFIG, "删除配置项", D, T_DEF, false, NO_SCOPES),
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
    "shell",
    "agent_run",
    "media_generate_video",
    "media_generate_image_advanced",
];

const EXTRA_EXCLUSIVE_TOOLS: &[&str] = &[
    "session_read_output",
    "code_exec",
    "job_input",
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
        g::BROWSER | g::DEVICE | g::INTERACTION | g::CONFIG | g::TOOL_SEARCH | g::SKILL | g::CONTEXT | g::GOAL | g::SCHEDULE | g::TODO => {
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
        g::TOOL_SEARCH | g::SKILL | g::CONTEXT | g::TODO | g::GOAL | g::CONFIG => {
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
        assert_eq!(TOOL_GROUPS.len(), 20);
        assert_eq!(TOOL_DESCRIPTORS.len(), 76);
        // 反例：幽灵工具 job_wait 已彻底清除，落回 Default 超时
        assert!(descriptor_for_tool("job_wait").is_none());
        assert_eq!(tool_timeout_class("job_wait"), ToolTimeoutClass::Default);
        // 正例：真实长等待与豁免工具精确声明
        assert_eq!(tool_timeout_class("agent_run"), ToolTimeoutClass::Exempt);
        assert_eq!(tool_timeout_class("shell"), ToolTimeoutClass::LongWait);
        assert_eq!(tool_timeout_class("browser_wait"), ToolTimeoutClass::LongWait);
        assert_eq!(tool_timeout_class("media_generate_video"), ToolTimeoutClass::LongWait);
    }

    #[test]
    fn exposure_tiers_and_mutation_metadata_match_contract() {
        for entry in ["skill_read", "skill_list", "tool_search"] {
            assert_eq!(
                descriptor_for_tool(entry).unwrap().exposure_tier,
                ToolExposureTier::Entry
            );
        }
        for core in [
            "list_files",
            "read_file",
            "write_file",
            "edit_file",
            "glob",
            "grep",
            "shell",
            "todo_write",
            "todo_read",
        ] {
            assert_eq!(
                descriptor_for_tool(core).unwrap().exposure_tier,
                ToolExposureTier::Core,
                "{core} should be Core"
            );
        }
        for deferred in ["browser_open", "device_apps", "config_patch", "apply_patch"] {
            assert_eq!(
                descriptor_for_tool(deferred).unwrap().exposure_tier,
                ToolExposureTier::Deferred
            );
        }
        assert!(is_workspace_mutating_tool("write_file"));
        assert!(is_workspace_mutating_tool("shell"));
        assert!(is_workspace_mutating_tool("context_export_file"));
        assert!(!is_workspace_mutating_tool("read_file"));
        assert_eq!(tool_invalidate_scopes("memory_write"), &[invalidate_scopes::MEMORY]);
        assert_eq!(
            tool_invalidate_scopes("edit_file"),
            &[invalidate_scopes::WORKSPACE]
        );
        assert_eq!(
            tool_invalidate_scopes("context_export_file"),
            &[invalidate_scopes::WORKSPACE]
        );
        assert_eq!(
            tool_invalidate_scopes("shell"),
            &[invalidate_scopes::WORKSPACE]
        );
        assert_eq!(tool_invalidate_scopes("media_generate_image"), &[invalidate_scopes::MEDIA]);
        assert!(tool_invalidate_scopes("read_file").is_empty());
        // 占用档位与互斥资源槽单源契约校验（确保硬编码名单零幽灵工具名）
        for name in BACKGROUND_CAPABLE_TOOLS.iter().chain(EXTRA_EXCLUSIVE_TOOLS.iter()) {
            assert!(
                descriptor_for_tool(name).is_some(),
                "tool_occupancy hardcoded tool `{name}` missing from TOOL_DESCRIPTORS"
            );
        }
        assert_eq!(tool_occupancy("read_file"), ToolOccupancy::ForegroundParallel);
        assert_eq!(tool_occupancy("write_file"), ToolOccupancy::ForegroundExclusive);
        assert_eq!(tool_occupancy("job_input"), ToolOccupancy::ForegroundExclusive);
        assert_eq!(tool_occupancy("agent_interrupt"), ToolOccupancy::ForegroundExclusive);
        assert_eq!(tool_occupancy("shell"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("agent_run"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("media_generate_video"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_occupancy("media_generate_image_advanced"), ToolOccupancy::BackgroundCapable);
        assert_eq!(tool_resource_lock("write_file"), ToolResourceLock::WorkspaceWrite);
        assert_eq!(tool_resource_lock("context_export_file"), ToolResourceLock::WorkspaceWrite);
        assert_eq!(tool_resource_lock("browser_open"), ToolResourceLock::Browser);
        assert_eq!(tool_resource_lock("device_touch"), ToolResourceLock::Device);
        assert_eq!(tool_resource_lock("read_file"), ToolResourceLock::None);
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
