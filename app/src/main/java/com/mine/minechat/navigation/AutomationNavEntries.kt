package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.automation.AutomationModelScreen
import com.mine.minechat.feature.automation.AutomationPrefsScreen
import com.mine.minechat.feature.automation.AutomationPresetScreen
import com.mine.minechat.feature.automation.AutomationScreen
import com.mine.minechat.feature.automation.AutomationTaskDetailScreen
import com.mine.minechat.feature.automation.AutomationTaskEditorScreen
import com.mine.minechat.feature.automation.AutomationToolScreen
import com.mine.minechat.feature.automation.navigation.AutomationModelRoute
import com.mine.minechat.feature.automation.navigation.AutomationPrefsRoute
import com.mine.minechat.feature.automation.navigation.AutomationPresetRoute
import com.mine.minechat.feature.automation.navigation.AutomationRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskEditorRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskRoute
import com.mine.minechat.feature.automation.navigation.AutomationToolRoute

// 自动化家族 entry 装配：列表 → 详情 → 偏好设置 → 模型/预设/工具，外加编辑器（新建/改身份）。
// 每一页各占一条路由：系统返回/手势返回只弹一层，永不跨层落回设置根页。
internal fun EntryProviderScope<NavKey>.automationEntries(backStack: NavBackStack<NavKey>) {
    entry<AutomationRoute> {
        AutomationScreen(
            onBack = { backStack.removeLastOrNull() },
            onOpenTask = { id -> backStack.add(AutomationTaskRoute(id)) },
            onCreateTask = { backStack.add(AutomationTaskEditorRoute()) },
        )
    }
    entry<AutomationTaskRoute> { key ->
        AutomationTaskDetailScreen(
            taskId = key.taskId,
            onBack = { backStack.removeLastOrNull() },
            onEdit = { id -> backStack.add(AutomationTaskEditorRoute(id)) },
            onPrefs = { id -> backStack.add(AutomationPrefsRoute(id)) },
            // 删除 = 详情页已不存在，弹一层回列表
            onDeleted = { backStack.removeLastOrNull() },
        )
    }
    entry<AutomationPrefsRoute> { key ->
        AutomationPrefsScreen(
            taskId = key.taskId,
            onBack = { backStack.removeLastOrNull() },
            onOpenModel = { id -> backStack.add(AutomationModelRoute(id)) },
            onOpenPreset = { id -> backStack.add(AutomationPresetRoute(id)) },
            onOpenTool = { id -> backStack.add(AutomationToolRoute(id)) },
        )
    }
    entry<AutomationModelRoute> { key ->
        AutomationModelScreen(taskId = key.taskId, onBack = { backStack.removeLastOrNull() })
    }
    entry<AutomationPresetRoute> { key ->
        AutomationPresetScreen(taskId = key.taskId, onBack = { backStack.removeLastOrNull() })
    }
    entry<AutomationToolRoute> { key ->
        AutomationToolScreen(taskId = key.taskId, onBack = { backStack.removeLastOrNull() })
    }
    entry<AutomationTaskEditorRoute> { key ->
        AutomationTaskEditorScreen(
            taskId = key.taskId,
            onBack = { backStack.removeLastOrNull() },
            // 保存 = 弹回上一层（新建回列表、编辑回详情；详情从热流自动刷新）
            onSaved = { backStack.removeLastOrNull() },
        )
    }
}
