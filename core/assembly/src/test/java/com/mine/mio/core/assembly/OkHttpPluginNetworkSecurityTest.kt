package com.mine.mio.core.assembly

import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginHttp
import com.mine.mio.core.plugin.PluginHttpRequest
import com.mine.mio.core.plugin.PluginWebSocketListener
import com.mine.mio.core.plugin.PluginWsConnectRequest
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OkHttpPluginNetworkSecurityTest {

    @Test
    fun `OkHttpPluginHttpClient caps text response at MAX_TEXT_RESPONSE_BYTES and strips cross-origin credentials`() {
        val targetAuth = AtomicReference<String?>()
        val targetCookie = AtomicReference<String?>()
        val targetProxyAuth = AtomicReference<String?>()

        val serverB = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serverB.createContext("/land") { ex ->
            targetAuth.set(ex.requestHeaders.getFirst("Authorization"))
            targetCookie.set(ex.requestHeaders.getFirst("Cookie"))
            targetProxyAuth.set(ex.requestHeaders.getFirst("Proxy-Authorization"))
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        serverB.start()

        val serverA = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serverA.createContext("/huge-text") { ex ->
            ex.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            ex.sendResponseHeaders(200, 0)
            val chunk = ByteArray(64 * 1024) { 'A'.code.toByte() }
            ex.responseBody.use { out ->
                runCatching {
                    // Stream 17 MiB > PluginHttp.MAX_TEXT_RESPONSE_BYTES (16 MiB)
                    repeat(272) { out.write(chunk) }
                }
            }
        }
        serverA.createContext("/redir") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:${serverB.address.port}/land")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        serverA.start()

        try {
            val baseA = "http://127.0.0.1:${serverA.address.port}"
            val httpClient = OkHttpPluginHttpClient(OkHttpClient())

            // 1. Oversized text response (> 16 MiB) must fail cleanly without OOM
            val ex = assertThrows(PluginException::class.java) {
                httpClient.execute(
                    PluginHttpRequest(
                        url = "$baseA/huge-text",
                        allowedDomains = setOf("127.0.0.1"),
                    ),
                )
            }
            assertTrue(ex.message.orEmpty().contains("16 MB") || ex.message.orEmpty().contains("上限"), ex.message)

            // 2. Cross-origin redirect strips Authorization, Cookie, and Proxy-Authorization
            val resp = httpClient.execute(
                PluginHttpRequest(
                    url = "$baseA/redir",
                    headers = mapOf(
                        "Authorization" to "Bearer secret",
                        "Cookie" to "session=abc",
                        "Proxy-Authorization" to "Basic xyz",
                    ),
                    allowedDomains = setOf("127.0.0.1"),
                ),
            )
            assertEquals(200, resp.status)
            assertNull(targetAuth.get())
            assertNull(targetCookie.get())
            assertNull(targetProxyAuth.get())
        } finally {
            serverA.stop(0)
            serverB.stop(0)
        }
    }

    @Test
    fun `OkHttpPluginHttpClient and OkHttpPluginWebSocketClient block DNS rebinding to loopback or IMDS`() {
        val rebindingOkHttp = OkHttpClient.Builder()
            .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
            .build()

        // HTTP client DNS rebinding rejection
        val httpClient = OkHttpPluginHttpClient(rebindingOkHttp)
        val httpEx = assertThrows(PluginException::class.java) {
            httpClient.execute(PluginHttpRequest(url = "http://rebind-victim.example.test/secret", allowedDomains = null))
        }
        assertTrue(httpEx.message.orEmpty().contains("SSRF"), httpEx.message)

        // WebSocket client DNS rebinding rejection
        val wsClient = OkHttpPluginWebSocketClient(rebindingOkHttp)
        val errLatch = CountDownLatch(1)
        val errRef = AtomicReference<String>("")
        val handle = wsClient.connect(
            PluginWsConnectRequest(url = "ws://rebind-victim.example.test/ws", allowedDomains = null),
            object : PluginWebSocketListener {
                override fun onOpen() = Unit
                override fun onMessage(text: String) = Unit
                override fun onClosed(code: Int, reason: String) = Unit
                override fun onError(message: String) {
                    errRef.set(message)
                    errLatch.countDown()
                }
            },
        )
        try {
            assertTrue(errLatch.await(5, TimeUnit.SECONDS), "WebSocket DNS 重绑定应触发 onError 回调")
            assertTrue(errRef.get().contains("SSRF"), errRef.get())
        } finally {
            handle.close(1000, "done")
        }
    }

    @Test
    fun `runBoundedProcess drains heavy stderr without deadlock and enforces timeout cleanly`() {
        val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        // 1. Heavy stderr (> 32 KiB) while stdout is short must not deadlock
        val noisyPb = if (isWin) {
            ProcessBuilder(
                "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "[Console]::Error.Write('E' * 40000); [Console]::Out.Write('OK_OUT')",
            )
        } else {
            ProcessBuilder("sh", "-c", "head -c 40000 /dev/zero | tr '\\0' 'E' >&2; printf 'OK_OUT'")
        }
        val noisyRes = runBoundedProcess(noisyPb, timeoutMs = 10_000L, maxStreamBytes = 8 * 1024)
        assertFalse(noisyRes.timedOut)
        assertEquals(0, noisyRes.exitCode)
        assertEquals("OK_OUT", noisyRes.stdout)
        assertTrue(noisyRes.stderr.length <= 8 * 1024)

        // 2. Hanging child must time out and be terminated promptly
        val hangPb = if (isWin) {
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", "Start-Sleep -Seconds 30")
        } else {
            ProcessBuilder("sh", "-c", "sleep 30")
        }
        val start = System.currentTimeMillis()
        val hangRes = runBoundedProcess(hangPb, timeoutMs = 500L)
        val elapsed = System.currentTimeMillis() - start
        assertTrue(hangRes.timedOut, "挂起子进程必须触发超时")
        assertTrue(elapsed < 8_000L, "超时后必须及时强杀返回，实际耗时 ${elapsed}ms")
    }
}
