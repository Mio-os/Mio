package com.mine.minechat.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.feature.automation.navigation.AutomationRoute
import com.mine.minechat.feature.automation.navigation.AutomationScopeAssistantRoute
import com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode
import com.mine.minechat.feature.automation.navigation.AutomationScopeSessionRoute
import com.mine.minechat.feature.automation.navigation.AutomationTaskEditorRoute
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationScopeNavigationTest {
    private val navigation = AutomationScopeNavigation()
    private val origin = AutomationTaskEditorRoute()
    private val stack = mutableListOf<NavKey>(AutomationRoute(), origin)
    private val selected = mutableListOf<AutomationTarget>()

    private fun open(
        mode: AutomationScopePickerMode,
        apply: suspend (AutomationTarget) -> AutomationScopeResult = {
            selected.add(it)
            AutomationScopeResult.APPLIED
        },
    ): AutomationScopeAssistantRoute {
        val route = AutomationScopeAssistantRoute(mode)
        navigation.opener(stack, origin)(route, apply)
        return route
    }

    @Test
    fun `选助手只应用一次 然后返回原表单`() = runBlocking {
        val route = open(AutomationScopePickerMode.ASSISTANT)
        assertEquals(AutomationScopeResult.APPLIED, navigation.chooseAssistant(stack, route, "a1"))
        assertEquals(origin, stack.last())
        assertEquals(listOf(AutomationTarget.Assistant("a1")), selected)
        assertFalse(navigation.owns(route))
    }

    @Test
    fun `返回能改助手 取消清除两步且保留原范围`() = runBlocking {
        val route = open(AutomationScopePickerMode.SESSION)
        navigation.chooseAssistant(stack, route, "a1")
        val first = stack.last() as AutomationScopeSessionRoute
        assertEquals("a1", first.assistantId)
        navigation.back(stack, first)
        assertEquals(route, stack.last())
        assertTrue(navigation.owns(route))
        navigation.chooseAssistant(stack, route, "a2")
        val second = stack.last() as AutomationScopeSessionRoute
        assertEquals("a2", second.assistantId)
        navigation.finish(stack, second)
        assertEquals(listOf(AutomationRoute(), origin), stack)
        assertTrue(selected.isEmpty())
        assertFalse(navigation.owns(route))
    }

    @Test
    fun `过期会话保留选择页 有效会话带所属助手回表单`() = runBlocking {
        val route = open(AutomationScopePickerMode.SESSION) { target ->
            if (target.anchorId == "gone") AutomationScopeResult.MISSING_SESSION else {
                selected.add(target)
                AutomationScopeResult.APPLIED
            }
        }
        navigation.chooseAssistant(stack, route, "a1")
        val sessionRoute = stack.last() as AutomationScopeSessionRoute
        val expired = AutomationTarget.Session("gone", "a1")
        assertEquals(AutomationScopeResult.MISSING_SESSION, navigation.apply(stack, sessionRoute, expired))
        assertEquals(sessionRoute, stack.last())
        val valid = AutomationTarget.Session("s1", "a1")
        assertEquals(AutomationScopeResult.APPLIED, navigation.apply(stack, sessionRoute, valid))
        assertEquals(origin, stack.last())
        assertEquals(listOf(valid), selected)
    }
}
