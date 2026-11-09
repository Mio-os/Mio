package com.mine.minechat.feature.automation.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 自动化任务页路由（设置域子页；从设置页进入）
@Serializable
data class AutomationRoute(val anchorSessionId: String? = null) : NavKey

// 任务详情子页（列表 → 详情）：独立路由 ⇒ 系统返回/手势返回只弹这一层，回列表。
// 2026-11-09 修：详情/编辑器原为 VM 内部页面状态机（不进栈），系统返回直接弹掉整个
// AutomationRoute 落回设置根页——子页必须是一等路由，返回才归栈管。
@Serializable
data class AutomationTaskRoute(val taskId: String) : NavKey

// 任务编辑器子页（taskId null = 新建）：详情 → 编辑；保存后弹回上一层（新建回列表、编辑回详情）
@Serializable
data class AutomationTaskEditorRoute(val taskId: String? = null) : NavKey
