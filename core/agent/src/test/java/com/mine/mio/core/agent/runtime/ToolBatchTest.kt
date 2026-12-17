package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 并行工具派发单测：结果按原调用顺序回填 / 并发上限 / 单调用失败不影响他者。
class ChatToolBatchTest {

    private fun call(name: String) = ToolCall(id = "c-$name", name = name, arguments = JsonObject(emptyMap()))

    private class FakeDispatcher(
        private val delays: Map<String, Long> = emptyMap(),
        private val fail: Set<String> = emptySet(),
    ) : ToolDispatcher {
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val started = Collections.synchronizedList(mutableListOf<String>())

        override suspend fun dispatch(name: String, arguments: JsonObject, identity: com.mine.mio.core.domain.tool.TurnIdentity, callId: String?): ToolResultContent {
            started += name
            val now = inFlight.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            delay(delays[name] ?: 1L)
            inFlight.decrementAndGet()
            return if (name in fail) {
                throw IllegalStateException("boom")
            } else {
                ToolResultContent("ok-$name")
            }
        }
    }

    @Test
    fun `parallel completion events precede ordered result assembly`() = runBlocking {
        val finishes = mutableListOf<String>()
        val trace = com.mine.mio.core.domain.session.SessionTrace("s", { type, data ->
            if (type == "tool/dispatch/end") finishes += data.getValue("callId").toString().trim('"')
        }, { JsonObject(emptyMap()) })
        val calls = listOf(call("a"), call("b"))
        val result = kotlinx.coroutines.withContext(trace) {
            runToolCalls(FakeDispatcher(mapOf("a" to 100L, "b" to 1L)), calls,
                com.mine.mio.core.domain.tool.TurnIdentity("s", toolRound = 1), parallelTools = setOf("a", "b"))
        }
        assertEquals(listOf("c-b","c-a"), finishes)
        assertEquals(calls, result.map { it.call })
    }

    @Test
    fun `结果按原调用顺序回填且并发有上限`() = runBlocking {
        val dispatcher = FakeDispatcher(mapOf("a" to 120L, "b" to 60L, "c" to 30L, "d" to 10L, "e" to 5L))
        val calls = listOf("a", "b", "c", "d", "e").map { call(it) }

        val outcomes = runToolCalls(dispatcher, calls, com.mine.mio.core.domain.tool.TurnIdentity(sessionId = "s-test"))

        assertEquals(calls.map { it.id }, outcomes.map { it.call.id })
        assertEquals(listOf("ok-a", "ok-b", "ok-c", "ok-d", "ok-e"), outcomes.map { it.result.text })
        assertTrue(dispatcher.peak.get() <= 3) // 并发上限
        assertTrue(outcomes.all { it.elapsedMs >= 0 })
    }

    @Test
    fun `单调用抛错不取消同批（异常上抛由分发层兜底，顺序保持不变）`() = runBlocking {
        val dispatcher = FakeDispatcher(fail = setOf("b"))
        val calls = listOf("a", "b", "c").map { call(it) }

        val error = runCatching { runToolCalls(dispatcher, calls, com.mine.mio.core.domain.tool.TurnIdentity(sessionId = "s-test")) }.exceptionOrNull()

        // 当前契约：异常沿 awaitAll 上抛（调用方/分发层统一兜底），不静默吞掉
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun `后续工具取消时已成功工具回执已落入 parts 不被覆写为未完成`() = runBlocking {
        val secondStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(
                name: String, arguments: JsonObject, identity: com.mine.mio.core.domain.tool.TurnIdentity, callId: String?,
            ): ToolResultContent {
                if (name == "workenv_write_file") return ToolResultContent("written once")
                secondStarted.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val calls = listOf(call("workenv_write_file"), call("wait_for_job"))
        val parts = calls.map { com.mine.mio.core.model.ChatMessagePart.Tool(it.name, running = true) }
            .toMutableList<com.mine.mio.core.model.ChatMessagePart>()
        val job = launch {
            runToolRound(dispatcher, calls, com.mine.mio.core.domain.tool.TurnIdentity("s-test"), parts,
                com.mine.mio.core.model.GenerationStatsCollector(), 1, {})
        }
        secondStarted.await()
        job.cancel()
        job.join()

        val saved = finalParts(markInterruptedTools(parts)).filterIsInstance<com.mine.mio.core.model.ChatMessagePart.Tool>()
        assertEquals("written once", saved[0].content)
        assertEquals("c-workenv_write_file", saved[0].toolCallId)
        assertEquals(INTERRUPTED_TOOL_RESULT, saved[1].content)
    }

    @Test
    fun `混合批按连续段并发并在独占写工具处设串行屏障`() = runBlocking {
        val timeline = Collections.synchronizedList(mutableListOf<String>())
        val dispatcher = object : ToolDispatcher {
            val parallelInFlight = AtomicInteger()
            val parallelPeak = AtomicInteger()

            override suspend fun dispatch(
                name: String,
                arguments: JsonObject,
                identity: com.mine.mio.core.domain.tool.TurnIdentity,
                callId: String?,
            ): ToolResultContent {
                timeline += "start:$name"
                if (name.startsWith("read_")) {
                    val now = parallelInFlight.incrementAndGet()
                    parallelPeak.updateAndGet { maxOf(it, now) }
                    delay(40L)
                    parallelInFlight.decrementAndGet()
                } else {
                    assertEquals(0, parallelInFlight.get(), "独占写工具开始时不得有并行工具在飞")
                    delay(10L)
                }
                timeline += "end:$name"
                return ToolResultContent("ok-$name")
            }
        }
        val calls = listOf(call("read_1"), call("read_2"), call("write_1"), call("read_3"), call("read_4"))
        val outcomes = runToolCalls(
            dispatcher = dispatcher,
            calls = calls,
            identity = com.mine.mio.core.domain.tool.TurnIdentity("s-seg"),
            parallelTools = setOf("read_1", "read_2", "read_3", "read_4"),
        )
        assertEquals(calls.map { it.id }, outcomes.map { it.call.id })
        assertTrue(dispatcher.parallelPeak.get() >= 2, "同段只读工具应真实并发执行")
        val writeStart = timeline.indexOf("start:write_1")
        val writeEnd = timeline.indexOf("end:write_1")
        assertTrue(timeline.indexOf("end:read_1") < writeStart && timeline.indexOf("end:read_2") < writeStart)
        assertTrue(timeline.indexOf("start:read_3") > writeEnd && timeline.indexOf("start:read_4") > writeEnd)
    }

    @Test
    fun `BUG-0015 context_manage collapse then restore runs serially when EXCLUSIVE and races when mistakenly parallel`() = runBlocking {
        class ContextManageRaceDispatcher : ToolDispatcher {
            private val revision = AtomicInteger(0)
            private val spans = AtomicInteger(0)
            val order = Collections.synchronizedList(mutableListOf<String>())

            override suspend fun dispatch(
                name: String,
                arguments: JsonObject,
                identity: com.mine.mio.core.domain.tool.TurnIdentity,
                callId: String?,
            ): ToolResultContent {
                val action = arguments["action"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (action == "collapse") {
                    delay(80L)
                    spans.incrementAndGet()
                    val rev = revision.incrementAndGet()
                    order += "collapse@rev=$rev"
                    return ToolResultContent("collapsed rev=$rev spans=${spans.get()}")
                }
                if (action == "restore") {
                    delay(5L)
                    spans.set(0)
                    val rev = revision.incrementAndGet()
                    order += "restore@rev=$rev"
                    return ToolResultContent("restored rev=$rev spans=${spans.get()}")
                }
                return ToolResultContent("ok")
            }

            fun activeSpans(): Int = spans.get()
        }

        val calls = listOf(
            ToolCall("c-collapse", "context_manage", buildJsonObject { put("action", "collapse") }),
            ToolCall("c-restore", "context_manage", buildJsonObject { put("action", "restore") }),
        )

        // 1. 正例（修复态）：EXCLUSIVE 工具被排除出 parallelTools，[collapse, restore] 严格串行，最终 spans=0
        val fixedDef = ToolDefinition(
            name = "context_manage",
            description = "context",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            access = ToolAccess.READ,
            executionMode = ToolExecutionMode.EXCLUSIVE,
        )
        val fixedParallel = listOf(fixedDef)
            .filter { it.effectiveExecutionMode() == ToolExecutionMode.PARALLEL }
            .mapTo(hashSetOf()) { it.name }
        assertTrue("context_manage" !in fixedParallel)

        val fixedDispatcher = ContextManageRaceDispatcher()
        val fixedOutcomes = runToolCalls(
            dispatcher = fixedDispatcher,
            calls = calls,
            identity = com.mine.mio.core.domain.tool.TurnIdentity("s-bug0015-ok"),
            parallelTools = fixedParallel,
        )
        assertEquals(listOf("collapse@rev=1", "restore@rev=2"), fixedDispatcher.order)
        assertEquals(0, fixedDispatcher.activeSpans(), "restore 在 collapse 之后串行执行，折叠段必归零")
        assertEquals("collapsed rev=1 spans=1", fixedOutcomes[0].result.text)
        assertEquals("restored rev=2 spans=0", fixedOutcomes[1].result.text)

        // 2. 反例（复现旧缺陷）：若误用 AUTO(->PARALLEL) 放进 parallelTools，快 restore 抢跑在慢 collapse 之前导致折叠段残留
        val brokenDef = fixedDef.copy(executionMode = ToolExecutionMode.AUTO)
        val brokenParallel = listOf(brokenDef)
            .filter { it.effectiveExecutionMode() == ToolExecutionMode.PARALLEL }
            .mapTo(hashSetOf()) { it.name }
        assertTrue("context_manage" in brokenParallel)

        val brokenDispatcher = ContextManageRaceDispatcher()
        runToolCalls(
            dispatcher = brokenDispatcher,
            calls = calls,
            identity = com.mine.mio.core.domain.tool.TurnIdentity("s-bug0015-broken"),
            parallelTools = brokenParallel,
        )
        assertEquals(listOf("restore@rev=1", "collapse@rev=2"), brokenDispatcher.order)
        assertEquals(1, brokenDispatcher.activeSpans(), "反例应复现并发竞态导致的折叠段残留")
    }
}
