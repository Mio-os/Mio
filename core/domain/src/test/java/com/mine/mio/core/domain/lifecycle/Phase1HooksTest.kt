package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase1HooksTest {

    @Test
    fun `opt_in hooks only match when enabled and follow enabledHooks order`() = runBlocking {
        val registry = TurnPipelineRegistry()
        val trace = mutableListOf<String>()

        fun turnHook(id: String, prio: Int) = object : TurnLifecycleHook {
            override val id = id
            override val priority = prio
            override suspend fun onTurnSettled(context: TurnSettledContext) {
                trace += id
            }
        }

        registry.registerTurnHook(turnHook("global_1", 50), HookScope.Global)
        registry.registerTurnHook(turnHook("opt_a", 10), HookScope.OptIn("p_a:extract", "p_a"))
        registry.registerTurnHook(turnHook("opt_b", 500), HookScope.OptIn("p_b:audit", "p_b"))

        // 未启用 opt_in 时仅跑全局钩子
        registry.turnPipeline(sessionId = "s1", enabledHooks = emptyList())
            .runTurnSettled(TurnSettledContext("s1", "r1", "completed"))
        assertEquals(listOf("global_1"), trace)

        // 显式指定顺序 ["p_b:audit", "p_a"] -> 即使 opt_b priority=500 > opt_a priority=10，也按用户列表顺序执行
        trace.clear()
        registry.turnPipeline(sessionId = "s1", enabledHooks = listOf("p_b:audit", "p_a"))
            .runTurnSettled(TurnSettledContext("s1", "r2", "completed"))
        assertEquals(listOf("global_1", "opt_b", "opt_a"), trace)
    }

    @Test
    fun `subagent pipeline supports modify, block, end and emits audit records`() = runBlocking {
        val registry = TurnPipelineRegistry()
        val records = mutableListOf<HookExecutionRecord>()
        val ended = mutableListOf<SubagentEndContext>()

        registry.registerSubagentHook(
            object : SubagentLifecycleHook {
                override val id = "mod_hook"
                override val priority = 10
                override suspend fun onSubagentStart(context: SubagentStartContext): SubagentStartDecision =
                    SubagentStartDecision.Modify(overrideInputText = "rewritten", maxSteps = 4)

                override suspend fun onSubagentEnd(context: SubagentEndContext) {
                    ended += context
                }
            },
        )
        registry.registerSubagentHook(
            object : SubagentLifecycleHook {
                override val id = "block_hook"
                override val priority = 20
                override suspend fun onSubagentStart(context: SubagentStartContext): SubagentStartDecision =
                    if (context.title == "forbidden") SubagentStartDecision.Block("denied") else SubagentStartDecision.Allow
            },
        )

        val pipe = registry.subagentPipeline(sessionId = "sub1", onRecord = { records += it })
        val ok = pipe.runStart(
            SubagentStartContext(
                sessionId = "sub1",
                parentSessionId = "p1",
                assistantId = "a1",
                title = "worker",
                modelId = "m1",
                source = RunSource.SUBAGENT,
                input = listOf(ChatMessagePart.Text("orig")),
            ),
        )
        assertNull(ok.blockedReason)
        assertEquals("rewritten", (ok.input.single() as ChatMessagePart.Text).content)
        assertEquals(4, ok.maxSteps)

        val blocked = pipe.runStart(
            SubagentStartContext(
                sessionId = "sub2",
                parentSessionId = "p1",
                assistantId = "a1",
                title = "forbidden",
                modelId = "m1",
                source = RunSource.SUBAGENT,
                input = listOf(ChatMessagePart.Text("orig")),
            ),
        )
        assertEquals("denied", blocked.blockedReason)

        pipe.runEnd(SubagentEndContext("sub1", "p1", "a1", "worker", "completed", "done", null, 42L))
        assertEquals(1, ended.size)
        assertTrue(records.any { it.event == "subagent/start" && it.outcome == HookOutcome.BLOCKED })
        assertTrue(records.any { it.event == "subagent/end" && it.outcome == HookOutcome.COMPLETED })
    }

    @Test
    fun `agent hook bus dispatches request after and compact error without crashing`() = runBlocking {
        val registry = TurnPipelineRegistry()
        var afterSeen: RequestAfterContext? = null
        var compactErrSeen: CompactErrorContext? = null

        registry.registerStepHook(
            id = "telemetry",
            hook = object : AgentHook {
                override suspend fun onRequestAfter(context: RequestAfterContext) {
                    afterSeen = context
                }

                override suspend fun onCompactError(context: CompactErrorContext) {
                    compactErrSeen = context
                }
            },
            scope = HookScope.OptIn("telemetry:watch", "telemetry"),
        )

        val bus = registry.stepHookBusFor(sessionId = "s1", enabledHooks = listOf("telemetry:watch"))
        bus.notifyRequestAfter(
            RequestAfterContext(
                step = 2,
                modelId = "gpt-test",
                textLength = 120,
                toolCallCount = 1,
                promptTokens = 100,
                completionTokens = 40,
                totalTokens = 140,
                durationMs = 350L,
                sessionId = "s1",
            ),
        )
        bus.notifyCompactError(
            CompactErrorContext(
                step = 2,
                messageCount = 18,
                error = "summary timeout",
                sessionId = "s1",
            ),
        )

        assertEquals(140, afterSeen?.totalTokens)
        assertEquals("summary timeout", compactErrSeen?.error)
    }
}
