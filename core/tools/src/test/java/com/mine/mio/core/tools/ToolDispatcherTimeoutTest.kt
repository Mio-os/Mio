package com.mine.mio.core.tools

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 工具分发统一外层超时围栏单测：超时返回可读 TOOL_TIMEOUT、timeoutMs=0 豁免、外部取消必须穿透。
class ToolDispatcherTimeoutTest {

    private class FakeCatalog(private val list: List<Tool>) : ToolCatalog {
        override fun all(): List<Tool> = list
        override fun findByName(name: String): Tool? = list.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private fun fakeTool(
        name: String,
        timeoutMs: Long? = null,
        access: ToolAccess = ToolAccess.READ,
        block: suspend () -> ToolResultContent,
    ): Tool = object : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = name,
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            access = access,
            timeoutMs = timeoutMs,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = block()
    }

    @Test
    fun `工具超外层默认超时返回结构化TOOL_TIMEOUT不崩循环`() = runBlocking {
        val slow = fakeTool("slow_read") {
            delay(500L)
            ToolResultContent("too late")
        }
        val dispatcher = ToolDispatcherImpl(FakeCatalog(listOf(slow)), defaultTimeoutMs = 40L)
        val result = dispatcher.dispatch("slow_read", JsonObject(emptyMap()), TurnIdentity("s1"))

        assertTrue(result.isError)
        assertTrue(result.text.startsWith("TOOL_TIMEOUT:"), "实际=${result.text}")
    }

    @Test
    fun `显式声明timeoutMs为0时豁免外层超时`() = runBlocking {
        val exempt = fakeTool("long_running", timeoutMs = 0L) {
            delay(60L)
            ToolResultContent("done")
        }
        val dispatcher = ToolDispatcherImpl(FakeCatalog(listOf(exempt)), defaultTimeoutMs = 20L)
        val result = dispatcher.dispatch("long_running", JsonObject(emptyMap()), TurnIdentity("s1"))

        assertFalse(result.isError)
        assertEquals("done", result.text)
    }

    @Test
    fun `外部协程取消必须透传不得误转为TOOL_TIMEOUT`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val hanging = fakeTool("hang_tool", timeoutMs = 5_000L) {
            started.complete(Unit)
            awaitCancellation()
        }
        val dispatcher = ToolDispatcherImpl(FakeCatalog(listOf(hanging)), defaultTimeoutMs = 5_000L)
        var caughtCancel = false
        val job = launch {
            try {
                dispatcher.dispatch("hang_tool", JsonObject(emptyMap()), TurnIdentity("s1"))
            } catch (_: CancellationException) {
                caughtCancel = true
            }
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(caughtCancel, "外部取消必须作为 CancellationException 穿透")
    }

    @Test
    fun `ToolDefinition的effectiveExecutionMode默认对READ并行对WRITE与UNKNOWN独占`() {
        val read = ToolDefinition("r", "", JsonObject(emptyMap()), ToolSource.LOCAL, access = ToolAccess.READ)
        val write = ToolDefinition("w", "", JsonObject(emptyMap()), ToolSource.LOCAL, access = ToolAccess.WRITE)
        val unknown = ToolDefinition("u", "", JsonObject(emptyMap()), ToolSource.MCP, access = ToolAccess.UNKNOWN)
        val forced = unknown.copy(executionMode = ToolExecutionMode.PARALLEL)

        assertEquals(ToolExecutionMode.PARALLEL, read.effectiveExecutionMode())
        assertEquals(ToolExecutionMode.EXCLUSIVE, write.effectiveExecutionMode())
        assertEquals(ToolExecutionMode.EXCLUSIVE, unknown.effectiveExecutionMode())
        assertEquals(ToolExecutionMode.PARALLEL, forced.effectiveExecutionMode())
    }
}
