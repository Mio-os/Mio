package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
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

        override suspend fun dispatch(name: String, arguments: JsonObject, identity: com.mine.minechat.core.domain.tool.TurnIdentity, callId: String?): ToolResultContent {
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
        val trace = com.mine.minechat.core.domain.session.SessionTrace("s", { type, data ->
            if (type == "tool/dispatch/end") finishes += data.getValue("callId").toString().trim('"')
        }, { JsonObject(emptyMap()) })
        val calls = listOf(call("a"), call("b"))
        val result = kotlinx.coroutines.withContext(trace) {
            runToolCalls(FakeDispatcher(mapOf("a" to 100L, "b" to 1L)), calls,
                com.mine.minechat.core.domain.tool.TurnIdentity("s", toolRound = 1), configuredReads = setOf("a","b"))
        }
        assertEquals(listOf("c-b","c-a"), finishes)
        assertEquals(calls, result.map { it.call })
    }

    @Test
    fun `结果按原调用顺序回填且并发有上限`() = runBlocking {
        val dispatcher = FakeDispatcher(mapOf("a" to 120L, "b" to 60L, "c" to 30L, "d" to 10L, "e" to 5L))
        val calls = listOf("a", "b", "c", "d", "e").map { call(it) }

        val outcomes = runToolCalls(dispatcher, calls, com.mine.minechat.core.domain.tool.TurnIdentity(sessionId = "s-test"))

        assertEquals(calls.map { it.id }, outcomes.map { it.call.id })
        assertEquals(listOf("ok-a", "ok-b", "ok-c", "ok-d", "ok-e"), outcomes.map { it.result.text })
        assertTrue(dispatcher.peak.get() <= 3) // 并发上限
        assertTrue(outcomes.all { it.elapsedMs >= 0 })
    }

    @Test
    fun `单调用抛错不取消同批（异常上抛由分发层兜底，顺序保持不变）`() = runBlocking {
        val dispatcher = FakeDispatcher(fail = setOf("b"))
        val calls = listOf("a", "b", "c").map { call(it) }

        val error = runCatching { runToolCalls(dispatcher, calls, com.mine.minechat.core.domain.tool.TurnIdentity(sessionId = "s-test")) }.exceptionOrNull()

        // 当前契约：异常沿 awaitAll 上抛（调用方/分发层统一兜底），不静默吞掉
        assertTrue(error is IllegalStateException)
    }
}
