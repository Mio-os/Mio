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

/**
 * 半路截断判定回归：**流到尾却没收到任何结束标记 = 必须 Failed，不许静默当成功**。
 *
 * 为什么必须单独测：主干流尾那个 `when` 有三分支，其中「都无 → Failed」是最容易被重构吃掉的一条
 * （它长得像兜底，实际是**正确性**：上游把连接掐了，若补一个 Done，上层会把半句话当完整回复落库、
 * 计入统计、并当作正常轮次继续——用户看到的是一条说到一半就断的消息后面没有任何提示）。
 *
 * 测两条互补路径，钉住「哨兵决定性」而不是「有没有数据」：
 * 1. 有正文、有 EOF、**无 [DONE]/无 finish_reason** → Failed(「连接提前断开」)，且**先收到正文增量**；
 * 2. 同样的正文 + 一个 `finish_reason` 非空 chunk → Done，不报错。
 * 两条只差一个结束标记，故能精确证明判定依据是标记本身。
 */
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

    /**
     * 起一个只回固定 SSE 正文、随后正常 EOF 的假服务端，收集全部事件。
     *
     * ⚠ **写完必须等一小会再 close**：若写完立刻 `close()`，内核在接收缓冲区里还有未读数据时
     * 会发 RST 而不是 FIN，客户端已到手的字节可能被一并丢弃——实测表现为「事件列表里一个
     * TextDelta 都没有」（诊断跑三组对照：留 300ms 的三组均正确返回 `[TextDelta, Failed]`）。
     * 这不是被测代码的问题，是裸 ServerSocket 假服务端的固有坑，故这里留一个小间隙。
     */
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
                    // 发完先停 300ms 再关：让客户端把缓冲区读空，避免 RST 丢字节（见函数 KDoc）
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
