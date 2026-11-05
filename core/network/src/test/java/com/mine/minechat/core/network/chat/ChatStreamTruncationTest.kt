package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.http.HttpClients
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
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
}
