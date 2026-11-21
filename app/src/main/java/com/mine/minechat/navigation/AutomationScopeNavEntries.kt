package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.feature.automation.AutomationScopeAssistantScreen
import com.mine.minechat.feature.automation.AutomationScopeSessionScreen
import com.mine.minechat.feature.automation.navigation.AutomationScopeAssistantRoute
import com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode
import com.mine.minechat.feature.automation.navigation.AutomationScopeSessionRoute
import com.mine.minechat.feature.automation.navigation.OpenAutomationScopePicker

@Composable
internal fun rememberAutomationScopeNavigation(stack: List<NavKey>): AutomationScopeNavigation {
    val navigation: AutomationScopeNavigation = viewModel()
    LaunchedEffect(stack, navigation) {
        snapshotFlow { stack.lastOrNull() }.collect(navigation::discardClosed)
    }
    return navigation
}

// 活动级只保留当前选择链的返回地址，实际配置仍归来源表单的 ViewModel。
internal class AutomationScopeNavigation : ViewModel() {
    private data class Request(
        val origin: NavKey,
        val assistantRoute: AutomationScopeAssistantRoute,
        val apply: suspend (AutomationTarget) -> AutomationScopeResult,
    )

    private var request: Request? = null

    fun opener(stack: MutableList<NavKey>, origin: NavKey): OpenAutomationScopePicker = { route, apply ->
        if (stack.lastOrNull() == origin) {
            request = Request(origin, route, apply)
            stack.add(route)
        }
    }

    fun discardClosed(top: NavKey?) {
        if (request?.assistantRoute != assistantRoute(top)) request = null
    }

    fun owns(route: NavKey): Boolean = request?.assistantRoute == assistantRoute(route) && request != null

    suspend fun chooseAssistant(
        stack: MutableList<NavKey>,
        route: AutomationScopeAssistantRoute,
        id: String,
    ): AutomationScopeResult {
        if (route.mode == AutomationScopePickerMode.ASSISTANT) {
            return apply(stack, route, AutomationTarget.Assistant(id))
        }
        if (stack.lastOrNull() != route || !owns(route)) return AutomationScopeResult.MISSING_TASK
        stack.add(AutomationScopeSessionRoute(route, id))
        return AutomationScopeResult.APPLIED
    }

    suspend fun apply(
        stack: MutableList<NavKey>,
        route: NavKey,
        target: AutomationTarget,
    ): AutomationScopeResult {
        val active = request?.takeIf { it.assistantRoute == assistantRoute(route) && it.origin in stack }
            ?: return AutomationScopeResult.MISSING_TASK
        if (stack.lastOrNull() != route) return AutomationScopeResult.MISSING_TASK
        val result = active.apply(target)
        if (result == AutomationScopeResult.APPLIED) finish(stack, route)
        return result
    }

    fun back(stack: MutableList<NavKey>, route: NavKey) {
        if (stack.lastOrNull() == route) stack.removeLastOrNull()
        discardClosed(stack.lastOrNull())
    }

    fun finish(stack: MutableList<NavKey>, route: NavKey) {
        if (stack.lastOrNull() != route) return
        stack.removeLastOrNull()
        if (route is AutomationScopeSessionRoute && stack.lastOrNull() == route.assistantRoute) stack.removeLastOrNull()
        discardClosed(stack.lastOrNull())
    }

    private fun assistantRoute(key: NavKey?): AutomationScopeAssistantRoute? = when (key) {
        is AutomationScopeAssistantRoute -> key
        is AutomationScopeSessionRoute -> key.assistantRoute
        else -> null
    }
}

internal fun EntryProviderScope<NavKey>.automationScopeEntries(
    stack: MutableList<NavKey>,
    navigation: AutomationScopeNavigation,
) {
    entry<AutomationScopeAssistantRoute> { route ->
        if (scopeEntryActive(stack, route, navigation)) AutomationScopeAssistantScreen(
            route = route,
            onBack = { navigation.back(stack, route) },
            onSelect = { id -> navigation.chooseAssistant(stack, route, id) },
        )
    }
    entry<AutomationScopeSessionRoute> { route ->
        if (scopeEntryActive(stack, route, navigation)) AutomationScopeSessionScreen(
            route = route,
            onBack = { navigation.back(stack, route) },
            onCancel = { navigation.finish(stack, route) },
            onSelect = { id -> navigation.apply(stack, route, AutomationTarget.Session(id, route.assistantId)) },
        )
    }
}

@Composable
private fun scopeEntryActive(
    stack: MutableList<NavKey>,
    route: NavKey,
    navigation: AutomationScopeNavigation,
): Boolean {
    val active = remember(route, navigation) { navigation.owns(route) }
    if (!active) LaunchedEffect(route) { navigation.finish(stack, route) }
    return active
}
