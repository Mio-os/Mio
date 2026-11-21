package com.mine.minechat.feature.automation.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.AutomationTarget
import kotlinx.serialization.Serializable

// 设置聚合页（全局）或聊天自动化任务列表（指定会话）。
@Serializable
data class AutomationRoute(val anchorSessionId: String? = null) : NavKey

// 任务详情 = 配置页（列表 → 详情，仅两层）：执行类型 / 范围 / 模型 / 预设 / 工具 / 触发 / 启停全在本页就地改。
// 2026-11-10 删掉「偏好设置 → 模型/预设/工具」三层子页：详情页即配置面。
@Serializable
data class AutomationTaskRoute(
    val taskId: String,
    val anchorSessionId: String? = null,
) : NavKey

// 新建任务表单。已有任务直接在详情配置页修改。
@Serializable
data class AutomationTaskEditorRoute(val taskId: String? = null, val anchorSessionId: String? = null) : NavKey

// 任务工具子页（详情「配置 → 工具」）：七分区工具开关（正文 = feature:tools TaskToolsBody 经 app slot 注入）。
@Serializable
data class AutomationTaskToolsRoute(val taskId: String) : NavKey
// 新建任务工具选择页，草稿由新建页的 ViewModel 持有。
@Serializable
data object AutomationDraftToolsRoute : NavKey

@Serializable
data class AutomationBindingsRoute(val taskId: String) : NavKey

@Serializable
data object AutomationDraftBindingsRoute : NavKey

@Serializable
enum class AutomationScopePickerMode { ASSISTANT, SESSION }

@Serializable
data class AutomationScopeAssistantRoute(
    val mode: AutomationScopePickerMode,
    val selectedAssistantId: String? = null,
    val selectedSessionId: String? = null,
) : NavKey

@Serializable
data class AutomationScopeSessionRoute(
    val assistantRoute: AutomationScopeAssistantRoute,
    val assistantId: String,
) : NavKey

typealias OpenAutomationScopePicker = (
    AutomationScopeAssistantRoute,
    suspend (AutomationTarget) -> AutomationScopeResult,
) -> Unit
