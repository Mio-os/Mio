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

/**
 * 停止按钮取消感知回归（2026-10-02 修「首字节等待期取消不掉」）。修复机制两条，各配一个
 * **平台无关**的断言（⚠ Windows JVM 的 Socket.close() 不唤醒他线程阻塞读——Android libcore
 * 会先 shutdown 故即时抛「Socket closed」，实证见当日对拍记录；因此测试不断言「阻塞读被打断」，
 * 只断言机制本身）：
 *  1. [cancel while awaiting first byte closes socket promptly]——零字节静默期按停止：
 *     看门狗协程（awaitCancellation → finally call.cancel()）须立即关 socket
 *     （服务端 3s 内观测到断连；修前永不关）；
 *  2. [cancel escapes heartbeat loop via ensureActive]——有心跳无 data 行时按停止：
 *     循环内 `job.ensureActive()` 须在下一行到达时抛 CancellationException 收栈
 *     （修前注释/心跳行不 emit、无挂起点，取消僵死到看门狗）。
 * 本地 ServerSocket 假服务端，不依赖外网。
 */
class ChatStreamCancelTest {

    private val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))

    private fun request(port: Int) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", listOf("hi"))),
        modelId = "test-model",
        provider = Provider(
            id = "p1",
            name = "local",
            type = ProviderType.OpenAI,
            baseUrls = mapOf(ProviderType.OpenAI to "http://127.0.0.1:$port"),
        ),
    )

    @Test
    fun `cancel while awaiting first byte closes socket promptly`() {
        // 独立 scope（非 runBlocking 子级）：Windows 上收流协程要僵到 120s 看门狗才收栈，
        // 不能让断言等它；僵尸协程随 scope.cancel 抑制、IO 线程是 daemon 不阻 JVM 退出
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val serverClosedLatch = CountDownLatch(1)
            ServerSocket(0).use { server ->
                Thread {
                    runCatching {
                        val s = server.accept()
                        // 只收不发（模拟服务端延迟思考）；读到 EOF/异常 = 客户端已关 socket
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
            // 响应头 + 每 100ms 一条 SSE 注释心跳、永不发 data：读循环每行都醒但修前无挂起点可查取消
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
            withTimeout(3_000) { job.join() } // 修前：无挂起点 → 僵死到看门狗 → 此处必超时红
        }
    }
}
