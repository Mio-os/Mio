package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.http.HttpClients
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

// 停滞阈值状态机回归：首字节前用宽阈值、进流后必须收窄为间隔阈值（注入宽 5s / 窄 1s，按耗时区间断言）
class ChatStreamTimeoutNarrowingTest {

    private fun repo(beforeFirstByte: Long, streaming: Long) = ChatStreamRepositoryImpl(
        http = HttpClients(NetworkDebugInterceptor(NetworkLogStore())),
        idleTimeoutBeforeFirstByteSeconds = beforeFirstByte,
        idleTimeoutStreamingSeconds = streaming,
    )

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

    @Test
    fun `收到首行后阈值收窄，静默超时按窄值而非宽值触发`() = runBlocking {
        ServerSocket(0).use { server ->
            Thread {
                runCatching {
                    val s = server.accept()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n".toByteArray())
                        // 发一行合法 data：进流 + 触发收窄
                        write("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\n".toByteArray())
                        flush()
                    }
                    // 之后永久静默，只能靠读超时收场
                    Thread.sleep(15_000)
                    runCatching { s.close() }
                }
            }.start()

            val events = mutableListOf<ChatStreamEvent>()
            val startedAt = System.nanoTime()
            // 超时契约是抛 IOException 交上层中断收尾（不是发 Failed），故断言耗时 + IO 异常
            val thrown = runCatching {
                repo(beforeFirstByte = 5, streaming = 1).stream(request(server.localPort)).collect { events += it }
            }.exceptionOrNull()
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            assertTrue(elapsedMs < 3_500) {
                "进流后静默按宽阈值(5s)收场 = 收窄未生效（实测 ${elapsedMs}ms；窄值 1s、宽值 5s、界 3.5s）"
            }
            assertTrue(thrown is java.io.IOException) {
                "静默超时必须抛 IO 异常交上层中断收尾，实际：$thrown；事件：$events"
            }
        }
    }
}
