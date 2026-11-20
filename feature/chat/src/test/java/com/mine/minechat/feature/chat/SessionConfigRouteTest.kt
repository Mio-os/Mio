package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.feature.chat.navigation.SessionConfigTarget
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.navigation.InterventionStepRoute
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SessionConfigRouteTest {
    @Test
    fun `配置路由往返序列化保留子会话身份`() {
        val route = SessionConfigRoute(SessionConfigTarget.Inject, SessionConfigOwner("child", "assistant"))

        assertEquals(route, Json.decodeFromString<SessionConfigRoute>(Json.encodeToString(route)))
    }

    @Test
    fun `工具页保留来源步骤和会话`() {
        val route = InterventionStepRoute(SessionConfigOwner("chat", "a"), RunPhase.BEFORE_COMMIT, "alpha", tools = true)
        assertEquals(route, Json.decodeFromString<InterventionStepRoute>(Json.encodeToString(route)))
    }

    @Test
    fun `步骤工具从当前会话起步并独立保存也可显式关闭全部`() {
        val parent = listOf("knowledge")
        val choices = InterventionChoices()
        val inherited = InterventionStep("a")
        val edited = inherited.toggleGroup("image", true, parent, choices)
        assertEquals(listOf("knowledge", "image"), edited.enabledGroups(emptyList(), choices))
        assertEquals(emptyList<String>(), inherited.toggleGroup("knowledge", false, parent, choices).toolGroups)
        assertEquals(parent, inherited.enabledGroups(parent, choices))
    }

    @Test
    fun `换序保留并发新增并跳过已删步骤`() {
        val items = listOf("a", "new", "b").map { InterventionStep(it) }
        assertEquals(listOf("b", "new", "a"), items.inOrder(listOf("gone", "b", "a")).map { it.id })
    }

    @Test
    fun `已有工具配置仍可解码并按组选取`() {
        val stored = """{"id":"a","toolNames":["draw","other"],"requiredTools":["draw"]}"""
        val step = Json.decodeFromString<InterventionStep>(stored)
        val choices = InterventionChoices(namesByGroup = mapOf("image" to setOf("draw", "inspect")))
        assertEquals(listOf("image"), step.enabledGroups(emptyList(), choices))
        assertEquals(setOf("other"), step.toggleGroup("image", false, emptyList(), choices).toolNames)
    }
}
