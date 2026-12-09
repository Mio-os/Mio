package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HookScopeAndMatcherTest {

    @Test
    fun `HookMatcher 支持通配、精确列表、正则与非法正则容错`() {
        assertTrue(HookMatcher.matches("workenv_read_file", null))
        assertTrue(HookMatcher.matches("workenv_read_file", "*"))
        assertTrue(HookMatcher.matches("workenv_read_file", "workenv_read_file|workenv_write_file"))
        assertFalse(HookMatcher.matches("web_search", "workenv_read_file|workenv_write_file"))
        assertTrue(HookMatcher.matches("mcp:github:create_issue", "^mcp:github:.*"))
        assertFalse(HookMatcher.matches("web_search", "[invalid("))
    }

    @Test
    fun `TurnPipelineRegistry 按 Global Session Assistant Run 作用域隔离并支持按作用域清理`() {
        val registry = TurnPipelineRegistry()
        fun hook(id: String) = object : TurnLifecycleHook { override val id = id }

        registry.registerTurnHook(hook("g"), HookScope.Global)
        registry.registerTurnHook(hook("a1"), HookScope.Assistant("asst-1"))
        registry.registerTurnHook(hook("s1"), HookScope.Session("sess-1"))
        registry.registerTurnHook(hook("s2"), HookScope.Session("sess-2"))
        registry.registerTurnHook(hook("r1"), HookScope.Run("run-1"))

        assertEquals(listOf("g", "a1", "s1", "r1"), registry.turnHooks("sess-1", "asst-1", "run-1").map { it.id })
        assertEquals(listOf("g", "s2"), registry.turnHooks("sess-2", "asst-2", "run-2").map { it.id })

        registry.clearScope(HookScope.Run("run-1"))
        assertEquals(listOf("g", "a1", "s1"), registry.turnHooks("sess-1", "asst-1", "run-1").map { it.id })

        registry.clearScope(HookScope.Session("sess-1"))
        assertEquals(listOf("g", "a1"), registry.turnHooks("sess-1", "asst-1", "run-1").map { it.id })

        // Global 不受 clearScope(Global) 影响
        registry.clearScope(HookScope.Global)
        assertEquals(listOf("g"), registry.turnHooks("sess-x").map { it.id })
    }

    @Test
    fun `SessionLifecyclePipeline 触发压缩重注入且 SessionContextDiff 对相同正文去重`() = runBlocking {
        val registry = TurnPipelineRegistry()
        var version = 1
        registry.registerSessionHook(
            object : SessionLifecycleHook {
                override val id = "plugin.rules"
                override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> =
                    listOf("规则版本 v$version（折叠 ${input.foldedCount} 条）")
            },
            HookScope.Session("s1"),
        )
        val records = mutableListOf<HookExecutionRecord>()
        val pipeline = registry.sessionPipeline("s1", "a1") { records += it }
        val diff = SessionContextDiff()

        val ctx1 = pipeline.run(SessionLifecycleInput("s1", "a1", SessionLifecycleSource.COMPACT, foldedCount = 6))
        val msg1 = diff.project(ctx1, SessionLifecycleSource.COMPACT)
        assertNotNull(msg1)
        assertTrue(msg1!!.texts.first().contains("规则版本 v1"))

        // 内容未变，不重复投影
        val msg2 = diff.project(ctx1, SessionLifecycleSource.COMPACT)
        assertNull(msg2)

        // 内容变化，重新投影
        version = 2
        val ctx3 = pipeline.run(SessionLifecycleInput("s1", "a1", SessionLifecycleSource.COMPACT, foldedCount = 6))
        val msg3 = diff.project(ctx3, SessionLifecycleSource.COMPACT)
        assertNotNull(msg3)
        assertTrue(msg3!!.texts.first().contains("规则版本 v2"))
        assertEquals(2, records.size)
        assertEquals(HookOutcome.COMPLETED, records.first().outcome)
    }

    @Test
    fun `BACKGROUND committed 钩子在托管作用域异步执行且记录审计事实`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val done = CompletableDeferred<String>()
            val records = mutableListOf<HookExecutionRecord>()
            val registry = TurnPipelineRegistry()
            registry.registerTurnHook(
                object : TurnLifecycleHook {
                    override val id = "bg.memory_extractor"
                    override val committedExecutionMode = HookExecutionMode.BACKGROUND
                    override suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
                        done.complete("${context.sessionId}:${context.replyId}")
                    }
                },
            )
            registry.turnPipeline("s1", onRecord = { synchronized(records) { records += it } })
                .notifyCommitted(
                    TurnCommittedContext("s1", "r1", listOf(ChatMessagePart.Text("hi")), RunSource.USER, RunContext()),
                    backgroundScope = scope,
                )
            assertEquals("s1:r1", withTimeout(3_000) { done.await() })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `TurnLifecyclePipeline 执行 beforeTurn 与 afterTurn 并上报审计记录`() = runBlocking {
        val records = mutableListOf<HookExecutionRecord>()
        val registry = TurnPipelineRegistry()
        registry.registerTurnHook(
            object : TurnLifecycleHook {
                override val id = "test.audit"
                override suspend fun beforeTurn(context: TurnBeforeContext) =
                    TurnBeforeResult.Continue(promptAdditions = listOf("extra"))
                override suspend fun afterTurn(context: TurnAfterContext) =
                    TurnAfterResult.Append(listOf(ChatMessagePart.Text(" + tail")))
            },
        )
        val turnCtx = TurnLifecycleContext(
            runId = "run-9",
            sessionId = "s9",
            replyId = "m9",
            identity = TurnIdentity("s9", "m9", RunSource.USER),
            assistant = Assistant(id = "a9", name = "A", avatar = ""),
            config = SessionConfig(),
            input = listOf(ChatMessagePart.Text("hello")),
        )
        val pipeline = registry.turnPipeline("s9", "a9", "run-9") { records += it }
        val before = pipeline.runBeforeTurn(turnCtx)
        assertEquals(listOf("extra"), before.promptAdditions)
        val after = pipeline.runAfterTurn(turnCtx, listOf(ChatMessagePart.Text("body")))
        assertEquals(2, after.size)
        assertEquals(listOf("turn/before", "turn/after"), records.map { it.event })
    }
}
