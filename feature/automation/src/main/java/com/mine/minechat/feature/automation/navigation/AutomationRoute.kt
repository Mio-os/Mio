package com.mine.minechat.feature.automation.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 自动化任务页路由（设置域子页；从设置页进入）
@Serializable
data class AutomationRoute(val anchorSessionId: String? = null) : NavKey

// 任务详情 = 配置页（列表 → 详情，仅两层）：执行类型 / 范围 / 模型 / 预设 / 工具 / 触发 / 启停全在本页就地改。
// 2026-11-10 删掉「偏好设置 → 模型/预设/工具」三层子页：详情页即配置面。
@Serializable
data class AutomationTaskRoute(val taskId: String, val inherited: Boolean = false) : NavKey

// 任务编辑器子页（taskId null = 新建）：新建走全量四轴表单；既有任务只改标题/提示词（其余在详情页）。
@Serializable
data class AutomationTaskEditorRoute(val taskId: String? = null, val anchorSessionId: String? = null) : NavKey

// 任务工具子页（详情「配置 → 工具」）：七分区工具开关（正文 = feature:tools TaskToolsBody 经 app slot 注入）。
@Serializable
data class AutomationTaskToolsRoute(val taskId: String) : NavKey