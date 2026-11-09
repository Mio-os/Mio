package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.automation.AutomationScreen
import com.mine.minechat.feature.automation.AutomationTaskDetailScreen
import com.mine.minechat.feature.automation.AutomationTaskEditorScreen
import com.mine.minechat.feature.automation.navigation.AutomationRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskEditorRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskRoute

// 自动化家族 entry 装配：列表 → 详情 → 编辑器，三页各占一条路由。
// 2026-11-09 修：子页原先只是 VM 内部页面态（不进栈），系统返回直接弹掉整条 AutomationRoute
// 落回设置根页——子页必须是一等路由，返回才归栈管。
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
            // 删除 = 详情页已不存在，弹一层回列表
            onDeleted = { backStack.removeLastOrNull() },
        )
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
