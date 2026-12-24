package com.mine.mio.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.feature.automation.navigation.AutomationRoute
import com.mine.mio.feature.automation.navigation.AutomationScopeSessionRoute
import com.mine.mio.feature.automation.navigation.AutomationTaskEditorRoute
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
        apply: suspend (AutomationTarget) -> AutomationScopeResult = {
            selected.add(it)
            AutomationScopeResult.APPLIED
        },
    ): AutomationScopeSessionRoute {
        val route = AutomationScopeSessionRoute()
        navigation.opener(stack, origin)(route, apply)
        return route
    }

    @Test
    fun `返回退出选择页并保留原范围`() = runBlocking {
        val route = open()
        assertEquals(route, stack.last())
        assertTrue(navigation.owns(route))
        navigation.back(stack, route)
        assertEquals(listOf(AutomationRoute(), origin), stack)
        assertTrue(selected.isEmpty())
        assertFalse(navigation.owns(route))
    }

    @Test
    fun `过期会话保留选择页 有效会话回表单`() = runBlocking {
        val route = open { target ->
            if (target.anchorId == "gone") AutomationScopeResult.MISSING_SESSION else {
                selected.add(target)
                AutomationScopeResult.APPLIED
            }
        }
        val expired = AutomationTarget.Session("gone")
        assertEquals(AutomationScopeResult.MISSING_SESSION, navigation.apply(stack, route, expired))
        assertEquals(route, stack.last())
        val valid = AutomationTarget.Session("s1")
        assertEquals(AutomationScopeResult.APPLIED, navigation.apply(stack, route, valid))
        assertEquals(origin, stack.last())
        assertEquals(listOf(valid), selected)
        assertFalse(navigation.owns(route))
    }

    @Test
    fun `popIfTop 防止退出转场重复弹栈且永不清空根路由`() {
        val root = AutomationRoute()
        val detail = AutomationTaskEditorRoute()
        val navStack = mutableListOf<NavKey>(root, detail)

        assertTrue(navStack.popIfTop(detail))
        assertEquals(listOf<NavKey>(root), navStack)

        // 退出转场期间再次触发同一页面的 onBack，不应误弹下层根路由
        assertFalse(navStack.popIfTop(detail))
        assertEquals(listOf<NavKey>(root), navStack)

        // 即使对根路由自身调用 popIfTop，也绝不能把栈清空至 size == 0
        assertFalse(navStack.popIfTop(root))
        assertEquals(listOf<NavKey>(root), navStack)
    }
}
