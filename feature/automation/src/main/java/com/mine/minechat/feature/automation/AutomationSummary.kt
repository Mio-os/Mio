package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind

// 自动化任务的人读摘要（列表副标题 / 详情底部共用）：
// 一行说清「怎么跑 · 在哪跑 · 何时跑」。

@Composable
internal fun executionLabel(execution: ExecutionKind): String = stringResource(
    when (execution) {
        ExecutionKind.DELIVER -> R.string.automation_execution_deliver
        ExecutionKind.INJECT -> R.string.automation_execution_task_only
        ExecutionKind.CHILD -> R.string.automation_execution_child
    },
)

// 范围名（锚类型 → 人读；SESSION = schedule_* 工具内部形态，列表里如实显示）
@Composable
internal fun scopeLabel(anchorType: String): String = stringResource(
    when (anchorType) {
        "SESSION" -> R.string.automation_scope_session
        "ASSISTANT" -> R.string.automation_scope_assistant
        else -> R.string.automation_scope_global
    },
)

// 列表气泡副标题：类型 · 范围 · 触发描述
@Composable
internal fun taskSummary(task: AutomationTask): String {
    val mode = task.recipe?.let { recipe -> when (recipe.mode) {
        com.mine.minechat.core.model.DispatchMode.RETURN_TO_PARENT -> "子代理回传"
        com.mine.minechat.core.model.DispatchMode.SILENT -> "仅执行任务"
        com.mine.minechat.core.model.DispatchMode.NEW_CHAT -> "交叉会话"
        null -> "未选择执行方式"
    } } ?: executionLabel(task.execution)
    val binding = if (task.presetBindingRequired) " · " +
        stringResource(R.string.automation_preset_required) else ""
    return "$mode · ${scopeLabel(task.anchorType)} · ${triggersDescription(task.triggers)}$binding"
}
