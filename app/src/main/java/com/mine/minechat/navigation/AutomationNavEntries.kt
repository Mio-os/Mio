package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.automation.AutomationScreen
import com.mine.minechat.feature.automation.AutomationTaskDetailScreen
import com.mine.minechat.feature.automation.AutomationTaskEditorScreen
import com.mine.minechat.feature.automation.AutomationToolsScreen
import com.mine.minechat.feature.automation.navigation.AutomationRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskEditorRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskToolsRoute
import com.mine.minechat.feature.tools.TaskToolsBody

// 自动化家族 entry 装配（2026-11-10 收口）：列表 → 详情（= 配置页）→ 编辑器/工具页。
// 工具页正文 = feature:tools 的 TaskToolsBody，此处（app 薄壳）注入——feature 间禁止互依赖。
// 快照槽：列表/详情点击先写值再 push，entry 读值送屏——转场首帧即终态（DetailSnapshotSlots）。
internal fun EntryProviderScope<NavKey>.automationEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<AutomationRoute> { key ->
        AutomationScreen(
            anchorSessionId = key.anchorSessionId,
            onBack = { backStack.removeLastOrNull() },
            onOpenTask = { task ->
                slots.automationTask.value = task
                val inherited = key.anchorSessionId != null && task.anchorType != "SESSION"
                backStack.add(AutomationTaskRoute(task.id, inherited))
            },
            onCreateTask = { backStack.add(AutomationTaskEditorRoute(anchorSessionId = key.anchorSessionId)) },
        )
    }
    entry<AutomationTaskRoute> { key ->
        AutomationTaskDetailScreen(
            taskId = key.taskId,
            inherited = key.inherited,
            onOpenSource = { backStack.add(AutomationTaskRoute(key.taskId)) },
            fallback = slots.automationTask.value,
            onBack = { backStack.removeLastOrNull() },
            onEdit = { task ->
                slots.automationTask.value = task
                backStack.add(AutomationTaskEditorRoute(task.id))
            },
            onOpenTools = { id -> backStack.add(AutomationTaskToolsRoute(id)) },
        )
    }
    entry<AutomationTaskToolsRoute> { key ->
        AutomationToolsScreen(
            taskId = key.taskId,
            onBack = { backStack.removeLastOrNull() },
            sections = { localTools, onToggleTool -> TaskToolsBody(localTools, onToggleTool) },
        )
    }
    entry<AutomationTaskEditorRoute> { key ->
        AutomationTaskEditorScreen(
            taskId = key.taskId,
            anchorSessionId = key.anchorSessionId,
            fallback = slots.automationTask.value,
            onBack = { backStack.removeLastOrNull() },
            // 保存 = 弹回上一层（新建回列表、编辑回详情；详情从热流自动刷新）
            onSaved = { backStack.removeLastOrNull() },
            tools = { localTools, onToggleTool -> TaskToolsBody(localTools, onToggleTool) },
        )
    }
}
