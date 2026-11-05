package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.http.HttpClients
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// 停止按钮取消感知回归：两条平台无关断言——首字节等待期取消须立即关 socket；心跳循环内取消须即时退出
class ChatStreamCancelTest {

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

    @Test
    fun `cancel while awaiting first byte closes socket promptly`() {
        // 独立 scope：僵尸协程随 scope.cancel 抑制，IO 线程是 daemon 不阻 JVM 退出
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val serverClosedLatch = CountDownLatch(1)
            ServerSocket(0).use { server ->
                Thread {
                    runCatching {
                        val s = server.accept()
                        // 只收不发（模拟服务端延迟思考）
                        runCatching { while (s.getInputStream().read() != -1) Unit }
                        serverClosedLatch.countDown()
                        runCatching { s.close() }
                    }
                }.start()
                val job = scope.launch { repo.stream(request(server.localPort)).collect { } }
                Thread.sleep(500) // 确保已建连并阻塞在等响应头
                job.cancel()
                check(serverClosedLatch.await(3, TimeUnit.SECONDS)) {
                    "取消后 3s 内服务端未观测到断连——call.cancel() 未即时触发（回归：停止在首字节等待期无效）"
                }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancel escapes heartbeat loop via ensureActive`() = runBlocking {
        ServerSocket(0).use { server ->
            // 响应头 + 每 100ms 一条 SSE 注释心跳、永不发 data
            Thread {
                runCatching {
                    val s = server.accept()
                    s.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n".toByteArray(),
                    )
                    val out = s.getOutputStream()
                    while (true) {
                        out.write(": keepalive\n\n".toByteArray())
                        out.flush()
                        Thread.sleep(100)
                    }
                }
            }.start()
            val job = launch { repo.stream(request(server.localPort)).collect { } }
            delay(500) // 确保已进流、正消费心跳行
            job.cancel()
            withTimeout(3_000) { job.join() } // 修前取消僵死到看门狗，此处必超时红
        }
    }
}
