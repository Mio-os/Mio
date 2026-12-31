package com.mine.mio.core.domain.tool

fun List<String>.withToolGroup(group: String, enabled: Boolean): List<String> =
    if (enabled) (this + group).distinct() else (this - group).distinct()

// 本地工具组 id 常量（精确 20 个标准组，与 Rust descriptors.rs 及 Desktop localToolMeta.ts 1:1 对齐）。
// 组 = 开关粒度（一开关管一组工具）；分区 = UI 显示归类（一分区可含多组，各组独立开关）。
// 默认全部关闭——用户手开才注入；tool_search 揭示 = 单次会话生效。

// ---- 搜索与网页分区 ----
const val WEB_SEARCH_TOOL_ID = "web_search"
const val GOOGLE_TOOL_ID = "google"
const val WEB_FETCH_TOOL_ID = "web_fetch"

// ---- 知识库分区 ----
const val KNOWLEDGE_TOOL_ID = "knowledge"

// ---- 文件与终端分区 ----
const val WORKSPACE_TOOL_ID = "workspace"

// ---- 媒体创作分区 ----
const val MEDIA_TOOL_ID = "media"

// ---- 长期记忆分区 ----
const val MEMORY_TOOL_ID = "memory"

// ---- 技能分区 ----
const val SKILL_TOOL_ID = "skill"

// ---- Agent 与编排分区 ----
const val AGENT_TOOL_ID = "agent"
const val SESSION_TOOL_ID = "session"
const val CONTEXT_TOOL_ID = "context"
const val JOB_TOOL_ID = "job"
const val INTERACTION_TOOL_ID = "interaction"
const val GOAL_TOOL_ID = "goal"
const val TODO_TOOL_ID = "todo"
const val SCHEDULE_TOOL_ID = "schedule"
const val TOOL_SEARCH_TOOL_ID = "tool_search"

// ---- Auto use 分区（设备操控与浏览器分组独立开关） ----
const val BROWSER_TOOL_ID = "browser"
const val DEVICE_TOOL_ID = "device"

// ---- 配置管理分区 ----
const val CONFIG_TOOL_ID = "config"

val ALL_BUILTIN_TOOL_GROUP_IDS: List<String> = listOf(
    WEB_SEARCH_TOOL_ID,
    GOOGLE_TOOL_ID,
    WEB_FETCH_TOOL_ID,
    KNOWLEDGE_TOOL_ID,
    WORKSPACE_TOOL_ID,
    MEDIA_TOOL_ID,
    MEMORY_TOOL_ID,
    SKILL_TOOL_ID,
    AGENT_TOOL_ID,
    SESSION_TOOL_ID,
    CONTEXT_TOOL_ID,
    JOB_TOOL_ID,
    INTERACTION_TOOL_ID,
    GOAL_TOOL_ID,
    TODO_TOOL_ID,
    SCHEDULE_TOOL_ID,
    TOOL_SEARCH_TOOL_ID,
    BROWSER_TOOL_ID,
    DEVICE_TOOL_ID,
    CONFIG_TOOL_ID,
)
