package com.mine.mio.core.domain.tool

fun List<String>.withToolGroup(group: String, enabled: Boolean): List<String> =
    if (enabled) (this + group).distinct() else (this - group).distinct()

// 本地工具组 id 常量（feature 层不能依赖工具实现模块，故放 core:domain）。
// 组 = 开关粒度（一开关管一组工具）；分区 = UI 显示归类（一分区可含多组，各组独立开关）。
// 默认全部关闭——用户手开才注入；search_tools 揭示 = 单次会话生效。

// ---- 搜索分区各组（独立开关） ----
const val WEB_SEARCH_TOOL_ID = "web_search_api"
const val VERCEL_GATEWAY_TOOL_ID = "vercel_gateway"
const val MOEGIRL_TOOL_ID = "moegirl"
const val GOOGLE_TOOL_ID = "google"
const val HANIME_TOOL_ID = "hanime"
const val WEBGRAB_TOOL_ID = "webgrab"

// ---- Agent 分区各组（独立开关） ----
const val AGENT_TOOL_ID = "agent"

// ---- 目标分区 ----
const val GOAL_TOOL_ID = "goal"

// ---- 任务清单分区 ----
const val TODO_TOOL_ID = "todo"

// ---- 定时唤醒分区 ----
const val SCHEDULE_TOOL_ID = "schedule"

// ---- 会话检索分区 ----
const val SESSION_TOOL_ID = "session"

// ---- 无损上下文视图分区 ----
const val CONTEXT_VIEW_TOOL_ID = "context_view"

// ---- 交互与交付分区 ----
const val INTERACTION_TOOL_ID = "interaction"

// ---- 后台作业分区 ----
const val JOB_TOOL_ID = "job"

// ---- 工具搜索（揭示通道本身，也可被关） ----
const val SEARCH_TOOL_ID = "search"

// ---- 知识库分区 ----
const val KNOWLEDGE_TOOL_ID = "knowledge"

// ---- 工作环境分区 ----
const val WORKENV_TOOL_ID = "workenv"

// ---- 图片分区 ----
const val VIDEO_TOOL_ID = "video_generation"
const val ADVANCED_IMAGE_TOOL_ID = "image_advanced"
const val IMAGE_TOOL_ID = "image"
const val READ_IMAGE_TOOL_ID = "read_image"

// ---- 记忆分区 ----
const val MEMORY_TOOL_ID = "memory"

// ---- 技能分区（skill/skill_list；目录资产住 filesDir/skills，文件操作走 workenv skills/ 根） ----
const val SKILL_TOOL_ID = "skill"

// ---- Auto use 分区（设备操控与浏览器分组独立开关） ----
const val DEVICE_TOOL_ID = "device"
const val MOBILE_TOOL_ID = DEVICE_TOOL_ID
const val BROWSER_TOOL_ID = "browser"

// ---- 配置管理分区（appconfig：AI 管理助手/预设/世界书/正则 的写口） ----
// 口径 = AI 的能力集与 UI 的能力集严格相等：工具直调 repository 写口（与 ViewModel 同一个函数），
// 零中间文件、零导入导出；UI 藏起来的入口（a1 删除 / 私有书删除）由 repo 守卫兜住，工具不自设闸。
const val APP_CONFIG_TOOL_ID = "appconfig"
