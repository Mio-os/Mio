package com.mine.mio.infra

import com.mine.mio.core.assembly.OkHttpPluginHttpClient
import com.mine.mio.core.domain.tool.PluginMediaBody
import com.mine.mio.core.plugin.PluginHttpRequest
import com.sun.net.httpserver.HttpServer
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.mine.mio.core.plugin.PluginException
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OkHttpPluginMediaBodyTest {
    @Test fun `取消阻塞上传会关闭socket并停止媒体写入`() = runBlocking {
        val accepted = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/blocked") { exchange ->
            try {
                exchange.requestBody.read()
                accepted.complete(Unit)
                release.await()
            } finally { exchange.close() }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val body = object : PluginMediaBody {
                override val length = 256L * 1024 * 1024
                override fun writeTo(destination: OutputStream) {
                    val buffer = ByteArray(64 * 1024)
                    try { repeat(4096) { destination.write(buffer) } }
                    finally { stopped.complete(Unit) }
                }
            }
            val running = scope.async { OkHttpPluginHttpClient(OkHttpClient()).executeAsync(PluginHttpRequest(
                "http://127.0.0.1:${server.address.port}/blocked", method = "PUT", timeoutMs = 60_000, resolvedBody = body)) }
            withTimeout(3_000) { accepted.await() }
            withTimeout(2_000) { running.cancelAndJoin(); stopped.await() }
            assertTrue(running.isCancelled)
        } finally { release.countDown(); server.stop(0); scope.cancel() }
    }

    @Test fun `持续返回字节仍受整个调用的超时限制`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow") { exchange ->
            runCatching {
                exchange.sendResponseHeaders(200, 1_000)
                exchange.responseBody.use { output ->
                    repeat(50) { output.write(1); output.flush(); Thread.sleep(100) }
                }
            }
            exchange.close()
        }
        server.start()
        try {
            val result = withTimeout(3_000) { runCatching {
                OkHttpPluginHttpClient(OkHttpClient()).executeAsync(PluginHttpRequest(
                    "http://127.0.0.1:${server.address.port}/slow", timeoutMs = 1_000))
            } }
            assertTrue(result.exceptionOrNull() is PluginException)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("超时"))
        } finally { server.stop(0) }
    }

    @Test fun `大媒体请求体按原始字节流发送且长度与哈希正确`() {
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        val count = 96
        val expected = MessageDigest.getInstance("MD5").apply { repeat(count) { update(chunk) } }.digest()
        var received = byteArrayOf()
        var length = 0L
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/put") { exchange ->
            length = exchange.requestHeaders.getFirst("Content-length").toLong()
            val digest = MessageDigest.getInstance("MD5")
            exchange.requestBody.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            received = digest.digest()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.close()
        }
        server.start()
        try {
            val body = object : PluginMediaBody {
                override val length = chunk.size.toLong() * count
                override fun writeTo(destination: OutputStream) { repeat(count) { destination.write(chunk) } }
            }
            val response = OkHttpPluginHttpClient(OkHttpClient()).execute(PluginHttpRequest(
                url = "http://127.0.0.1:${server.address.port}/put", method = "PUT", resolvedBody = body))
            assertTrue(response.ok)
            assertEquals(body.length, length)
            assertArrayEquals(expected, received)
        } finally { server.stop(0) }
    }
}
