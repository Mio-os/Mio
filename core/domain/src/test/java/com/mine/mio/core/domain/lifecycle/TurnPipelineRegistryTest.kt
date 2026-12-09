package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TurnPipelineRegistryTest {

    private fun turnContext(activities: MutableList<TurnActivity?> = mutableListOf()) = TurnLifecycleContext(
        runId = "r1",
        sessionId = "s1",
        replyId = "m1",
        identity = TurnIdentity("s1", "m1"),
        assistant = Assistant("a1", "Bot", ""),
        config = SessionConfig(chatModelId = "model1"),
        input = listOf(ChatMessagePart.Text("hello")),
        reportActivity = { activities += it },
    )

    @Test
    fun `turn hooks execute in priority order and support dynamic hot-unplug`() = runBlocking {
        val registry = TurnPipelineRegistry()
        val order = mutableListOf<String>()
        val activities = mutableListOf<TurnActivity?>()

        registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "late"
            override val priority = 200
            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                order += id
                context.turn.reportActivity(TurnActivity(id, "BEFORE", "后置检查"))
                return TurnBeforeResult.Continue(materials = listOf(ChatMessagePart.Text("late-mat")))
            }
            override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
                order += "$id-after"
                return TurnAfterResult.Append(listOf(ChatMessagePart.Image("file:///cover.png")))
            }
        })
        val earlyReg = registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "early"
            override val priority = 10
            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                order += id
                context.turn.reportActivity(TurnActivity(id, "BEFORE", "检索资料"))
                return TurnBeforeResult.Continue(
                    materials = listOf(ChatMessagePart.Text("early-mat")),
                    promptAdditions = listOf("extra-context"),
                )
            }
        })

        val ctx = turnContext(activities)
        val before = registry.turnPipeline().runBeforeTurn(ctx)
        assertEquals(listOf("early", "late"), order)
        assertEquals(listOf(ChatMessagePart.Text("early-mat"), ChatMessagePart.Text("late-mat")), before.materials)
        assertEquals(listOf("extra-context"), before.promptAdditions)
        // 每个钩子退出后自动清零活动态
        assertEquals(null, activities.last())
        assertTrue(activities.any { it?.label == "检索资料" })
        assertTrue(activities.any { it?.label == "后置检查" })

        val finalParts = registry.turnPipeline().runAfterTurn(ctx, listOf(ChatMessagePart.Text("story")))
        assertEquals(listOf(ChatMessagePart.Text("story"), ChatMessagePart.Image("file:///cover.png")), finalParts)

        // 热拔除 early 钩子立即生效
        order.clear()
        earlyReg.unregister()
        registry.turnPipeline().runBeforeTurn(turnContext())
        assertEquals(listOf("late"), order)
    }

    @Test
    fun `beforeTurn short-circuit stops downstream hooks`() = runBlocking {
        val registry = TurnPipelineRegistry()
        var downstreamCalled = false
        registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "blocker"
            override val priority = 1
            override suspend fun beforeTurn(context: TurnBeforeContext) =
                TurnBeforeResult.ShortCircuit(listOf(ChatMessagePart.Text("instant")))
        })
        registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "downstream"
            override val priority = 2
            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                downstreamCalled = true
                return TurnBeforeResult.PASS
            }
        })
        val out = registry.turnPipeline().runBeforeTurn(turnContext())
        assertEquals(listOf(ChatMessagePart.Text("instant")), out.shortCircuitReply)
        assertEquals(false, downstreamCalled)
    }

    @Test
    fun `dynamic stepHookBus reflects live register and unregister`() = runBlocking {
        val registry = TurnPipelineRegistry()
        val bus = registry.stepHookBus
        assertEquals(null, bus.evaluatePreStep(1, listOf(PromptMessage("user", listOf("hi")))).rejectedReason)
        val reg = registry.registerStepHook("guard", object : AgentHook {
            override suspend fun onPreStep(step: Int, messages: List<PromptMessage>) = PreStepDecision.Reject("blocked")
        })
        assertEquals("blocked", bus.evaluatePreStep(1, emptyList()).rejectedReason)
        reg.unregister()
        assertEquals(null, bus.evaluatePreStep(1, emptyList()).rejectedReason)
    }
}
