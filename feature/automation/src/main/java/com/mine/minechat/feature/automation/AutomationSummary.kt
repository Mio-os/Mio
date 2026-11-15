package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.AFTER_RUN_IMAGE_TASK_ID
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID
import com.mine.minechat.core.model.ExecutionKind

// 自动化任务的人读摘要（列表副标题 / 详情底部共用）：
// 一行说清「怎么跑 · 在哪跑 · 何时跑」。

// 执行类型名（两形态）
@Composable
internal fun executionLabel(execution: ExecutionKind): String = stringResource(
    when (execution) {
        ExecutionKind.DELIVER -> R.string.automation_execution_deliver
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
internal fun taskSummary(task: AutomationTask): String =
    if (task.id == BEFORE_RUN_KNOWLEDGE_TASK_ID || task.id == AFTER_RUN_IMAGE_TASK_ID) {
        val trigger = if (task.id == AFTER_RUN_IMAGE_TASK_ID) R.string.automation_after_run else R.string.automation_before_run
        "${stringResource(trigger)} · ${scopeLabel(task.anchorType)}"
    } else {
        "${executionLabel(task.execution)} · ${scopeLabel(task.anchorType)} · ${triggersDescription(task.triggers)}"
    }