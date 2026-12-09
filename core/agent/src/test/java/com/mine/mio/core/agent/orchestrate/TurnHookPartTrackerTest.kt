package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.domain.automation.RoundAutomation
import com.mine.mio.core.domain.automation.RoundAutomationResult
import com.mine.mio.core.domain.command.SlashCommandTurnHook
import com.mine.mio.core.domain.lifecycle.HookExecutionRecord
import com.mine.mio.core.domain.lifecycle.HookOutcome
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TurnHookPartTrackerTest {

    private class CapturingListener : AgentLoopListener {
        val started = mutableListOf<Triple<String, String, String>>()
        val ended = mutableListOf<Pair<String, String>>()
        val snapshots = mutableListOf<List<ChatMessagePart>>()

        override fun onActivityStarted(hookId: String, stage: String, label: String) {
            started += Triple(hookId, stage, label)
        }

        override fun onActivityEnded(hookId: String, stage: String) {
            ended += hookId to stage
        }

        override fun onPartsSnapshot(parts: List<ChatMessagePart>) {
            snapshots += parts
        }
    }

    @Test
    fun `idle RoundAutomationTurnHook reports zero activity and emits zero bubble parts`() = runTest {
        val parts = mutableListOf<ChatMessagePart>()
        val listener = CapturingListener()
        val audits = mutableListOf<HookExecutionRecord>()
        val tracker = TurnHookPartTracker(parts, listener, {}, audits::add)
        val idleAutomation = object : RoundAutomation {
            override suspend fun before(
                identity: TurnIdentity,
                assistant: Assistant,
                config: SessionConfig,
                modelId: String,
                history: List<ChatMessage>,
                input: List<ChatMessagePart>,
                onActivity: (String) -> Unit,
            ): RoundAutomationResult = RoundAutomationResult()

            override fun after(sessionId: String, replyId: String, source: RunSource?, context: RunContext, onAttached: suspend () -> Unit) = Unit
        }
        val hook = RoundAutomationTurnHook(lazyOf(idleAutomation))
        val ctx = TurnLifecycleContext(
            runId = "run-1",
            sessionId = "s-1",
            replyId = "r-1",
            identity = TurnIdentity("s-1", "r-1"),
            assistant = Assistant(id = "a-1", name = "Mio", avatar = ""),
            config = SessionConfig(),
            input = listOf(ChatMessagePart.Text("hi")),
            reportActivity = tracker::onActivity,
        )
        hook.beforeTurn(TurnBeforeContext(ctx, emptyList(), emptyList(), emptyList(), emptyList()))
        tracker.onRecord(HookExecutionRecord(RoundAutomationTurnHook.HOOK_ID, "turn/before", HookOutcome.COMPLETED, 3L, null, "s-1", "run-1"))

        assertTrue(listener.started.isEmpty())
        assertTrue(listener.snapshots.isEmpty())
        assertTrue(parts.isEmpty())
        assertEquals(1, audits.size)
    }

    @Test
    fun `active hook updates running bubble part in place and settles on record`() {
        val parts = mutableListOf<ChatMessagePart>()
        val listener = CapturingListener()
        val tracker = TurnHookPartTracker(parts, listener, {}, {})

        tracker.onActivity(TurnActivity("plugin.review", "turn/before", "并行分析 1/2"))
        tracker.onActivity(TurnActivity("plugin.review", "turn/before", "并行分析 2/2"))
        tracker.onActivity(null)

        assertEquals(1, parts.size)
        val running = parts.single() as ChatMessagePart.Hook
        assertEquals("并行分析 2/2", running.title)
        assertTrue(running.running)
        assertEquals("running", running.status)

        tracker.onRecord(HookExecutionRecord("plugin.review", "turn/before", HookOutcome.COMPLETED, 85L, "注入 1 段上下文：检查通过"))
        assertEquals(1, parts.size)
        val settled = parts.single() as ChatMessagePart.Hook
        assertFalse(settled.running)
        assertEquals("completed", settled.status)
        assertEquals(85L, settled.durationMs)
        assertEquals("注入 1 段上下文：检查通过", settled.detail)
    }

    @Test
    fun `silent effectful hook materializes while slash command and noop hooks stay quiet`() {
        val parts = mutableListOf<ChatMessagePart>()
        val listener = CapturingListener()
        val tracker = TurnHookPartTracker(parts, listener, {}, {})

        tracker.onRecord(HookExecutionRecord(SlashCommandTurnHook.HOOK_ID, "turn/before", HookOutcome.BLOCKED, 2L, "帮助文本"))
        tracker.onRecord(HookExecutionRecord("builtin.other", "turn/before", HookOutcome.COMPLETED, 1L, null))
        assertTrue(parts.isEmpty())

        tracker.onRecord(HookExecutionRecord("plugin.guard", "turn/stopping", HookOutcome.BLOCKED, 14L, "请补充单测"))
        assertEquals(1, parts.size)
        val part = parts.single() as ChatMessagePart.Hook
        assertEquals("guard", part.title)
        assertEquals("blocked", part.status)
        assertEquals("请补充单测", part.detail)
        assertFalse(part.running)
    }
}
