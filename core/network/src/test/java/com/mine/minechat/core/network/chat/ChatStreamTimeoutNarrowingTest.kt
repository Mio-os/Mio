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

/**
 * 停滞阈值**状态机**回归：首字节前用宽阈值、**进流后必须收窄**为间隔阈值。
 *
 * 为什么必须单独测这条：`ChatStreamRepositoryImpl` 里 `source.timeout()` 被改写了两次——
 * 建流时设宽值（等模型开口，思考型模型 + 长 prompt 几十秒不吐字是常态），读到第一行后立即收窄
 * （进流后无字节到达即判链路半死）。这两次赋值之间没有任何结构约束保证「收窄真的发生」：
 * 少写一行、或在循环里漏进 `sawFirstLine` 分支，行为就退化成「一直用 120s 宽阈值」——
 * 表现为断流后要干等两分钟才报错，而所有既有测试都不会红（它们都在数据到达后立刻结束）。
 *
 * 断言方式（注入小阈值，不等真实 120s）：宽 5s / 窄 1s；服务端发完一行就静默。
 * - 若收窄生效 → 约 1s 后判失败；
 * - 若收窄未生效 → 要等 5s。
 * 取 3.5s 为界，两侧都留足余量，不受机器快慢影响。
 *
 * ⚠ Windows JVM 的 Socket.close() 不唤醒他线程阻塞读（Android libcore 会先 shutdown），
 * 故断言的是**耗时区间 + 终态事件**，不断言「阻塞读被打断」——与 [ChatStreamCancelTest] 同口径。
 */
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
                        // 发一行合法 data：进流 + 触发 sawFirstLine 收窄
                        write("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\n".toByteArray())
                        flush()
                    }
                    // 之后永久静默：不发 data、不发 [DONE]、不关连接 —— 只能靠读超时收场
                    Thread.sleep(15_000)
                    runCatching { s.close() }
                }
            }.start()

            val events = mutableListOf<ChatStreamEvent>()
            val startedAt = System.nanoTime()
            // 超时的**现行契约**是抛 IOException（InterruptedIOException / SocketTimeoutException），
            // 由上层中断收尾——不是发 Failed 事件（Failed 专用于「流自然结束但缺结束标记」）。
            // 故本测试断言「耗时 + 确实抛了 IO 异常」，不假设事件形态。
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
