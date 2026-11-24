package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket

// 半路截断判定回归：流到尾没收到结束标记必须 Failed，不许静默当成功；两条路径只差一个结束标记
class ChatStreamTruncationTest {

    private val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))

    private fun request(port: Int) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", listOf("hi"))),
        modelId = "test-model",
        provider = Provider(
            id = "p1",
            name = "local",
            type = ProviderType.OpenAI,
            baseUrl = "http://127.0.0.1:$port",
        ),
    )

    // 起一个只回固定 SSE 正文、随后正常 EOF 的假服务端，收集全部事件。
    // 写完必须等一小会再 close：立刻关会触发内核 RST 丢掉已到手字节
    private suspend fun collectAgainst(body: String): List<ChatStreamEvent> {
        ServerSocket(0).use { server ->
            Thread {
                runCatching {
                    val s = server.accept()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n".toByteArray())
                        write(body.toByteArray())
                        flush()
                    }
                    // 发完先停 300ms 再关：让客户端把缓冲区读空，避免 RST 丢字节
                    Thread.sleep(300)
                    runCatching { s.close() }
                }
            }.start()

            val events = mutableListOf<ChatStreamEvent>()
            runCatching { repo.stream(request(server.localPort)).collect { events += it } }
            return events
        }
    }

    @Test
    fun tracesActualRequestAndReportedCounts() = runBlocking {
        val events = mutableListOf<Pair<String, kotlinx.serialization.json.JsonObject>>()
        val trace = com.mine.mio.core.domain.session.SessionTrace("session", { type, fields -> events += type to fields },
            { kotlinx.serialization.json.buildJsonObject { put("runId", "run"); put("step", 1); put("attempt", 2) } })
        kotlinx.coroutines.withContext(trace) {
            collectAgainst("""data: {"choices":[{"delta":{"content":"text"}}]}

data: {"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":0}}}

data: [DONE]

""")
        }
        assertEquals(listOf("request/start", "request/first", "request/end"), events.map { it.first })
        val last = events.last().second
        assertEquals("run", last["runId"]!!.jsonPrimitive.content)
        assertEquals("completed", last["status"]!!.jsonPrimitive.content)
        assertEquals("100", last["input"]!!.jsonPrimitive.content)
        assertEquals("0", last["cacheRead"]!!.jsonPrimitive.content)
        assertTrue(events.all { it.second["requestId"] == last["requestId"] })
    }

    @Test
    fun `无结束标记的 EOF 判连接提前断开，且正文增量先到`() = runBlocking {
        val events = collectAgainst(
            "data: {\"choices\":[{\"delta\":{\"content\":\"半句\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"话\"}}]}\n\n",
        )

        assertEquals(
            listOf("半句", "话"),
            events.filterIsInstance<ChatStreamEvent.TextDelta>().map { it.text },
            "正文增量必须照常到达（内容由上层中断收尾落库）",
        )
        val failed = events.filterIsInstance<ChatStreamEvent.Failed>().singleOrNull()
        assertTrue(failed != null, "无结束标记的 EOF 必须报失败，实际事件：$events")
        assertTrue(failed!!.message.contains("提前断开")) { "失败文案应指明截断，实际：${failed.message}" }
        assertTrue(events.none { it is ChatStreamEvent.Done }) { "截断时不得补 Done——补了上层就会当完整回复" }
    }

    @Test
    fun `有 finish_reason 的 EOF 判正常收尾`() = runBlocking {
        val events = collectAgainst(
            "data: {\"choices\":[{\"delta\":{\"content\":\"半句\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n",
        )

        assertTrue(events.any { it is ChatStreamEvent.Done }) { "有结束标记必须正常收尾，实际事件：$events" }
        assertTrue(events.none { it is ChatStreamEvent.Failed }) { "有结束标记不得报截断，实际事件：$events" }
    }

    @Test
    fun `截断或畸形工具参数不得转为合法空对象执行`() = runBlocking {
        val partialTool = "data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"workenv_shell\",\"arguments\":\"{\\\"command\\\":\\\"ls\"}}]}}]}\n\n"
        val eofEvents = collectAgainst(partialTool)
        assertTrue(eofEvents.none { it is ChatStreamEvent.ToolCalls }, "EOF 截断不得发出 ToolCalls：$eofEvents")
        assertTrue(eofEvents.any { it is ChatStreamEvent.Failed }, "EOF 截断必须报错：$eofEvents")

        val lengthEvents = collectAgainst(partialTool + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n")
        assertTrue(lengthEvents.none { it is ChatStreamEvent.ToolCalls }, "length 截断畸形参数不得发出 ToolCalls：$lengthEvents")
        assertTrue(lengthEvents.any { it is ChatStreamEvent.Failed }, "length 截断畸形参数必须报错：$lengthEvents")
    }
}
