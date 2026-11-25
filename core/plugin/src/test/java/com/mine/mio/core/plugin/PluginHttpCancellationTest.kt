package com.mine.mio.core.plugin

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PluginHttpCancellationTest {
    @Test fun `异步与旧HTTP桥都中断阻塞客户端并保留取消`() = runBlocking {
        for (name in listOf("__mio_http_request", "mc_http_get", "mc_http_post")) {
            val entered = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val interrupted = AtomicBoolean(false)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val client = PluginHttpClient {
                entered.complete(Unit)
                try {
                    release.await()
                    PluginHttpResponse(200, true)
                } catch (failure: InterruptedException) {
                    interrupted.set(true)
                    throw failure
                } finally { stopped.complete(Unit) }
            }
            try {
                val bridge = PluginBridges.forPermissions(listOf("http"), client).getValue(name)
                val args = if (name == "__mio_http_request") listOf("""{"url":"https://example.test"}""")
                    else listOf("https://example.test", "payload")
                val running = scope.launch { bridge.call(args) }
                withTimeout(2_000) { entered.await() }
                withTimeout(2_000) { running.cancelAndJoin(); stopped.await() }
                assertTrue(running.isCancelled)
                assertTrue(interrupted.get(), name)
            } finally { release.countDown(); scope.cancel() }
        }
    }

    @Test fun `单请求总超时中断持续工作的同步适配器`() = runBlocking {
        val stopped = AtomicBoolean(false)
        val result = runCatching {
            PluginHttp.executeCheckedAsync(PluginHttpRequest("https://example.test", timeoutMs = 1_000),
                PluginHttpClient {
                    try { Thread.sleep(10_000); PluginHttpResponse(200, true) }
                    finally { stopped.set(true) }
                })
        }
        assertTrue(result.exceptionOrNull() is PluginException)
        assertEquals("网络请求超时", result.exceptionOrNull()?.message)
        assertTrue(stopped.get())
    }
}
