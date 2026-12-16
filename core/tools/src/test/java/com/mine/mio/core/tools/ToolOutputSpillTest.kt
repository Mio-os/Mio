package com.mine.mio.core.tools

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.local.ReadToolOutputTool
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolOutputSpillTest {

    private class FakeTool(override val definition: ToolDefinition, private val body: String) : Tool {
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
            ToolResultContent(body)
    }

    private class FakeCatalog(private vararg val tools: Tool) : ToolCatalog {
        override fun all(): List<Tool> = tools.toList()
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    @Test
    fun `超长输出自动落盘并揭示 read_tool_output 且支持切片与跨会话隔离`() = runBlocking {
        val dir = Files.createTempDirectory("mio-spill-test").toFile()
        try {
            val spillStore = ToolOutputSpillStore(dir)
            val reveals = ToolRevealRegistry()
            val middleMarker = "MIDDLE_PAYLOAD_42"
            val huge = "H".repeat(8_000) + middleMarker + "M".repeat(9_000) + "T".repeat(16_000)
            val hugeTool = FakeTool(
                ToolDefinition("dump", "dump", JsonObject(emptyMap()), ToolSource.LOCAL),
                huge,
            )
            val reader = ReadToolOutputTool(spillStore)
            val dispatcher = ToolDispatcherImpl(
                catalog = FakeCatalog(hugeTool, reader),
                spillStore = spillStore,
                revealRegistry = reveals,
            )

            val out = dispatcher.dispatch(
                name = "dump",
                arguments = JsonObject(emptyMap()),
                identity = TurnIdentity(sessionId = "sess-A"),
                callId = "call-1",
            )
            assertFalse(out.isError)
            assertTrue(out.text.startsWith("H".repeat(8_000)))
            assertTrue(out.text.endsWith("T".repeat(16_000)))
            assertFalse(out.text.contains(middleMarker))
            assertTrue(out.text.contains("完整输出已落盘"))
            assertTrue(ReadToolOutputTool.TOOL_NAME in reveals.revealed("sess-A"))

            val spillId = Regex("""spill_id=([A-Za-z0-9._-]+)""").find(out.text)!!.groupValues[1]

            // 同会话按 offset 精准读回被省略的中段
            val slice = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject {
                    put("spill_id", JsonPrimitive(spillId))
                    put("offset", 8_000)
                    put("limit", 100)
                },
                identity = TurnIdentity(sessionId = "sess-A"),
            )
            assertFalse(slice.isError)
            assertTrue(slice.text.contains(middleMarker))

            // 尾读模式
            val tail = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject {
                    put("spill_id", JsonPrimitive(spillId))
                    put("tail_chars", 20)
                },
                identity = TurnIdentity(sessionId = "sess-A"),
            )
            assertFalse(tail.isError)
            assertTrue(tail.text.endsWith("T".repeat(20)))

            // 脏入参四件套回归：tail_chars=0, limit=0, offset=0 必须走默认头读窗口而非夹成 1 字符
            val zeroDirty = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject {
                    put("spill_id", JsonPrimitive(spillId))
                    put("offset", 0)
                    put("limit", 0)
                    put("tail_chars", 0)
                },
                identity = TurnIdentity(sessionId = "sess-A"),
            )
            assertFalse(zeroDirty.isError, zeroDirty.text)
            assertTrue(zeroDirty.text.contains("H".repeat(200)), "tail_chars=0 不得夹成 1 字符尾读：${zeroDirty.text.take(200)}")

            // 未知幻觉字段必须被明确拦截
            val unknownArg = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject {
                    put("spill_id", JsonPrimitive(spillId))
                    put("__mio_unknown__", JsonPrimitive(1))
                },
                identity = TurnIdentity(sessionId = "sess-A"),
            )
            assertTrue(unknownArg.isError)
            assertTrue(unknownArg.text.contains("__mio_unknown__"))

            // 跨会话隔离：sess-B 禁止读 sess-A 的溢出文件
            val cross = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject { put("spill_id", JsonPrimitive(spillId)) },
                identity = TurnIdentity(sessionId = "sess-B"),
            )
            assertTrue(cross.isError)

            // 路径穿越拒绝
            val traversal = dispatcher.dispatch(
                name = ReadToolOutputTool.TOOL_NAME,
                arguments = buildJsonObject { put("spill_id", JsonPrimitive("../sess-A/$spillId")) },
                identity = TurnIdentity(sessionId = "sess-B"),
            )
            assertTrue(traversal.isError)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `四级作用域工具钩子命中且 toolPostExecute 按序链式传递`() = runBlocking {
        val registry = TurnPipelineRegistry()
        val seen = mutableListOf<String>()

        registry.registerStepHook(
            id = "assistant.hook",
            priority = 10,
            scope = HookScope.Assistant("asst-1"),
            hook = object : AgentHook {
                override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
                    seen += "assistant"
                    return result.copy(text = result.text + "+A")
                }
            },
        )
        registry.registerStepHook(
            id = "run.hook",
            priority = 20,
            scope = HookScope.Run("run-9"),
            hook = object : AgentHook {
                override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
                    seen += "run"
                    return result.copy(text = result.text + "+R")
                }
            },
        )
        registry.registerStepHook(
            id = "other.assistant",
            priority = 5,
            scope = HookScope.Assistant("asst-2"),
            hook = object : AgentHook {
                override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
                    seen += "wrong"
                    return result.copy(text = result.text + "+WRONG")
                }
            },
        )

        val tool = FakeTool(ToolDefinition("ping", "ping", JsonObject(emptyMap()), ToolSource.LOCAL), "base")
        val dispatcher = ToolDispatcherImpl(FakeCatalog(tool), hooks = registry.stepHookBus)
        val out = dispatcher.dispatch(
            name = "ping",
            arguments = JsonObject(emptyMap()),
            identity = TurnIdentity(sessionId = "s1", assistantId = "asst-1", runId = "run-9"),
        )
        assertEquals(listOf("assistant", "run"), seen)
        assertEquals("base+A+R", out.text)
    }
}
