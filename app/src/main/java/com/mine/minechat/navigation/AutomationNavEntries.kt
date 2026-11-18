package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.compose.runtime.remember
import com.mine.minechat.feature.automation.AutomationBindingsScreen
import com.mine.minechat.feature.automation.AutomationDraftBindingsScreen
import com.mine.minechat.feature.automation.navigation.AutomationBindingsRoute
import com.mine.minechat.feature.automation.navigation.AutomationDraftBindingsRoute
import com.mine.minechat.feature.automation.AutomationDraftToolsScreen
import com.mine.minechat.feature.automation.AutomationScreen
import com.mine.minechat.feature.automation.AutomationTaskDetailScreen
import com.mine.minechat.feature.automation.AutomationTaskEditorScreen
import com.mine.minechat.feature.automation.AutomationToolsScreen
import com.mine.minechat.feature.automation.navigation.AutomationDraftToolsRoute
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
    automationScopeEntries(backStack, slots.automationScope)
    entry<AutomationRoute> { key ->
        AutomationScreen(
            anchorSessionId = key.anchorSessionId,
            onBack = { backStack.removeLastOrNull() },
            onOpenTask = { task ->
                slots.automationTask.value = task
                backStack.add(AutomationTaskRoute(task.id, key.anchorSessionId))
            },
            onCreateTask = { backStack.add(AutomationTaskEditorRoute(anchorSessionId = key.anchorSessionId)) },
        )
    }
    entry<AutomationTaskRoute> { key ->
        AutomationTaskDetailScreen(
            taskId = key.taskId,
            anchorSessionId = key.anchorSessionId,
            fallback = slots.automationTask.value,
            onBack = { backStack.removeLastOrNull() },
            onOpenTools = { id -> backStack.add(AutomationTaskToolsRoute(id)) },
            onOpenBindings = { backStack.add(AutomationBindingsRoute(key.taskId)) },
            onOpenScope = slots.automationScope.opener(backStack, key),
        )
    }
    entry<AutomationBindingsRoute> { key ->
        AutomationBindingsScreen(key.taskId, onBack = { backStack.removeLastOrNull() })
    }
    entry<AutomationTaskToolsRoute> { key ->
        AutomationToolsScreen(
            taskId = key.taskId,
            onBack = { backStack.removeLastOrNull() },
            sections = { localTools, onToggleTool -> TaskToolsBody(localTools, onToggleTool) },
        )
    }
    entry<AutomationTaskEditorRoute> { key ->
        val closeEditor: () -> Unit = {
            if (backStack.lastOrNull() == key) {
                slots.automationDraftEditor.value = null
                backStack.removeLastOrNull()
            }
        }
        AutomationTaskEditorScreen(
            anchorSessionId = key.anchorSessionId,
            onBack = closeEditor,
            onSaved = closeEditor,
            onOpenTools = { editor ->
                slots.automationDraftEditor.value = editor
                backStack.add(AutomationDraftToolsRoute)
            },
            onOpenBindings = { editor ->
                slots.automationDraftEditor.value = editor
                backStack.add(AutomationDraftBindingsRoute)
            },
            onOpenScope = slots.automationScope.opener(backStack, key),
        )
    }
    entry<AutomationDraftToolsRoute> {
        AutomationDraftToolsScreen(
            viewModel = remember { slots.automationDraftEditor.value },
            onBack = {
                if (backStack.lastOrNull() == AutomationDraftToolsRoute) {
                    slots.automationDraftEditor.value = null
                    backStack.removeLastOrNull()
                }
            },
            sections = { localTools, onToggleTool -> TaskToolsBody(localTools, onToggleTool) },
        )
    }
    entry<AutomationDraftBindingsRoute> {
        AutomationDraftBindingsScreen(
            editor = remember { slots.automationDraftEditor.value },
            onBack = {
                if (backStack.lastOrNull() == AutomationDraftBindingsRoute) {
                    slots.automationDraftEditor.value = null
                    backStack.removeLastOrNull()
                }
            },
        )
    }
}
