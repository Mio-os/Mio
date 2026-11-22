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
        val route = InterventionStepRoute(SessionConfigOwner("chat", "a"), "alpha", tools = true)
        val encoded = Json.encodeToString(route)
        assertEquals(route, Json.decodeFromString<InterventionStepRoute>(encoded))
        assertEquals(route, Json.decodeFromString<InterventionStepRoute>(encoded.replaceFirst("{", """{"phase":"BEFORE_COMMIT",""")))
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
        val items = listOf("a", "new", "b").map { ListedStep(RunPhase.BEFORE_MAIN, InterventionStep(it)) }
        assertEquals(listOf("b", "new", "a"), items.inOrder(listOf("gone", "b", "a")).map { it.id })
    }

    @Test
    fun `统一列表的跨阶段拖动保存且每个阶段按其列表顺序执行`() {
        val before = RunPhase.BEFORE_MAIN
        val after = RunPhase.BEFORE_COMMIT
        val legacy = RunActionBinding("lookup", "context")
        val config = SessionConfig(runInterventions = listOf(
            RunIntervention(after, steps = listOf(InterventionStep("c"), InterventionStep("d"))),
            RunIntervention(before, actions = listOf(legacy), steps = listOf(InterventionStep("a"), InterventionStep("b"))),
        ))
        assertEquals(listOf("a", "b", "c", "d"), config.runInterventions.listedSteps().map { it.id })
        val order = listOf("d", "b", "c", "a")
        val saved = config.editSteps { it.inOrder(order) }
        val loaded = Json.decodeFromString<SessionConfig>(Json.encodeToString(saved))
        assertEquals(order, loaded.runInterventions.listedSteps().map { it.id })
        assertEquals(listOf("b", "a"), loaded.runInterventions.single { it.phase == before }.steps.map { it.id })
        assertEquals(listOf("d", "c"), loaded.runInterventions.single { it.phase == after }.steps.map { it.id })
        assertEquals(listOf(legacy), loaded.runInterventions.single { it.phase == before }.actions)
    }

    @Test
    fun `切换执行时机保留位置和绑定且仅在可用时读取候选回复`() {
        val step = InterventionStep("reply", context = StepContext.REPLY, updateReply = true,
            modelId = "m", presetId = "p", toolGroups = listOf("files"))
        val config = SessionConfig(runInterventions = listOf(
            RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(InterventionStep("first"))),
            RunIntervention(RunPhase.BEFORE_COMMIT, steps = listOf(step, InterventionStep("last"))),
        ))
        val saved = config.editSteps { rows -> rows.map { if (it.id == step.id) it.atPhase(RunPhase.BEFORE_MAIN) else it } }
        saved.runInterventions.validateInterventions()
        assertEquals(listOf("first", "reply", "last"), saved.runInterventions.listedSteps().map { it.id })
        assertEquals(step.copy(context = StepContext.NONE, updateReply = false, listPosition = 1),
            saved.runInterventions.single { it.phase == RunPhase.BEFORE_MAIN }.steps.last())
        val movedBack = saved.editSteps { rows -> rows.map { if (it.id == step.id) it.atPhase(RunPhase.BEFORE_COMMIT) else it } }
        assertEquals(listOf("reply", "last"), movedBack.runInterventions.single { it.phase == RunPhase.BEFORE_COMMIT }.steps.map { it.id })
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
