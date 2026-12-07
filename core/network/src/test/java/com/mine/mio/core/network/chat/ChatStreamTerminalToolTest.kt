package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.task.agent.TaskAgentRunner
import com.mine.mio.core.domain.task.agent.TaskAgentSpec
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.*
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// localhost SSE → 真实网络适配 → TaskAgentRunner → 内存计数工具，验证终态确实控制执行。
class ChatStreamTerminalToolTest {
    @Test
    fun `length 不放行完整 JSON 或尚未生成的参数`() = runBlocking {
        for (arguments in listOf("{\"value\":1}", "")) {
            assertRejected(run(ProviderType.OpenAI, openAiTool(arguments), openAiEnd("length"), "[DONE]"))
        }
    }

    @Test
    fun `正常终止允许合法无参工具且保留尾部用量`() = runBlocking {
        val result = run(ProviderType.OpenAI, openAiTool(""), openAiEnd("tool_calls"),
            """{"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":2}}""", "[DONE]")
        assertEquals(1, result.calls)
        assertEquals(JsonObject(emptyMap()), result.arguments)
        assertEquals(7, result.events.filterIsInstance<ChatStreamEvent.Done>().single().usage?.promptTokens)
    }

    @Test
    fun `服务端错误覆盖先前成功标记且不被 DONE 冲掉`() = runBlocking {
        assertRejected(run(ProviderType.OpenAI, openAiTool("{}"), openAiEnd("tool_calls"),
            """{"error":{"message":"upstream failed"}}""", "[DONE]"))
    }

    @Test
    fun `同帧异常终止保留正文但不执行工具`() = runBlocking {
        val result = run(ProviderType.OpenAI, openAiTool("{}"),
            """{"choices":[{"delta":{"content":"已生成的内容"},"finish_reason":"content_filter"}]}""", "[DONE]")
        assertRejected(result)
        assertEquals("已生成的内容", result.events.filterIsInstance<ChatStreamEvent.TextDelta>().single().text)
    }

    @Test
    fun `Responses incomplete 阻止执行而 completed 正常执行`() = runBlocking {
        val frames = arrayOf(
            """{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","call_id":"c1","name":"count","arguments":""}}""",
            """{"type":"response.function_call_arguments.delta","output_index":0,"delta":"{}"}""",
        )
        assertRejected(run(ProviderType.OpenAIResponses, *frames,
            """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}"""))
        assertEquals(1, run(ProviderType.OpenAIResponses, *frames, """{"type":"response.completed"}""").calls)
    }

    @Test
    fun `Claude 截断不能被 message_stop 放行而 tool_use 正常执行`() = runBlocking {
        val frames = arrayOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c1","name":"count","input":{}}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{}"}}""",
            """{"type":"content_block_stop","index":0}""",
        )
        for (reason in listOf("max_tokens", "model_context_window_exceeded")) {
            assertRejected(run(ProviderType.Claude, *frames, claudeEnd(reason), """{"type":"message_stop"}"""))
        }
        assertEquals(1, run(ProviderType.Claude, *frames, claudeEnd("tool_use"), """{"type":"message_stop"}""").calls)
    }

    @Test
    fun `Gemini MAX_TOKENS 阻止同帧工具而 STOP 正常执行`() = runBlocking {
        fun frame(reason: String) = """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"count","args":{}}}]},"finishReason":"$reason"}]}"""
        assertRejected(run(ProviderType.Google, frame("MAX_TOKENS")))
        assertEquals(1, run(ProviderType.Google, frame("STOP")).calls)
    }

    @Test
    fun `同帧正文尾巴先于工具开始事件交付`() = runBlocking {
        // 同帧「正文尾巴 + 工具分片」：工具开始必须先让位于本帧正文增量，
        // 否则正文尾巴会被排到工具行之后、拆成工具后的新正文段（真机表现为被截断后夹在工具之间）。
        val frames = arrayOf(
            """{"choices":[{"delta":{"role":"assistant","content":"好的。"}}]}""",
            """{"choices":[{"delta":{"content":"尾巴","tool_calls":[{"index":0,"id":"c1","function":{"name":"count","arguments":"{}"}}]}}]}""",
            openAiEnd("tool_calls"),
        )
        val events = run(ProviderType.OpenAI, *frames).events
        val textIdx = events.indexOfFirst { it is ChatStreamEvent.TextDelta && it.text == "尾巴" }
        val startIdx = events.indexOfFirst { it is ChatStreamEvent.ToolCallStart }
        assertTrue(textIdx >= 0 && startIdx >= 0, "应同时收到正文尾巴与工具开始事件: $events")
        assertTrue(textIdx < startIdx, "同帧正文尾巴必须早于工具开始事件: $events")
    }

    private fun assertRejected(result: Observed) {
        assertEquals(0, result.calls, "A failed response cannot execute any accumulated tool")
        assertEquals(1, result.events.count { it is ChatStreamEvent.Failed })
        assertTrue(result.events.none { it is ChatStreamEvent.Done || it is ChatStreamEvent.ToolCalls })
    }

    private fun openAiTool(arguments: String) =
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"count","arguments":${JsonPrimitive(arguments)}}}]}}]}"""
    private fun openAiEnd(reason: String) = """{"choices":[{"delta":{},"finish_reason":"$reason"}]}"""
    private fun claudeEnd(reason: String) = """{"type":"message_delta","delta":{"stop_reason":"$reason"}}"""
    private data class Observed(val calls: Int, val arguments: JsonObject?, val events: List<ChatStreamEvent>)

    private suspend fun run(type: ProviderType, vararg frames: String): Observed {
        val body = frames.joinToString("") { "data: $it\n\n" }.toByteArray()
        ServerSocket(0).use { server ->
            server.soTimeout = 5_000
            val serving = thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = socket.getInputStream()
                        val header = StringBuilder()
                        while (!header.endsWith("\r\n\r\n")) {
                            val b = input.read(); check(b >= 0); header.append(b.toChar())
                        }
                        val length = Regex("(?im)^Content-Length: (\\d+)").find(header)?.groupValues?.get(1)?.toInt() ?: 0
                        repeat(length) { check(input.read() >= 0) }
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(body); flush()
                        }
                    }
                }
            }
            val count = AtomicInteger()
            var received: JsonObject? = null
            val tool = object : Tool {
                override val definition = ToolDefinition("count", "in-memory counter", buildJsonObject {
                    put("type", "object"); put("properties", JsonObject(emptyMap()))
                }, ToolSource.LOCAL)
                override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
                    count.incrementAndGet(); received = arguments
                    return ToolResultContent("counted")
                }
            }
            val actual = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val events = mutableListOf<ChatStreamEvent>()
            val observed = object : ChatStreamRepository {
                override fun stream(request: ChatStreamRequest) = flow {
                    actual.stream(request).collect { events += it; emit(it) }
                }
            }
            val provider = Provider("local", "local", type, baseUrl = "http://127.0.0.1:${server.localPort}")
            TaskAgentRunner(observed).run(TaskAgentSpec(
                seed = listOf(PromptMessage("user", listOf("test"))),
                model = ModelInfo("test-model", "test-model", "test-model", provider.id),
                provider = provider, tools = listOf(tool), maxSteps = 1,
            ))
            serving.join(1_000)
            return Observed(count.get(), received, events)
        }
    }
}
