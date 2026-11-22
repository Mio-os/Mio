package com.mine.minechat.core.network.debug

import com.mine.minechat.core.model.NetworkLogEntry
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class NetworkLogRetentionTest {
    @TempDir lateinit var cache: File

    private fun entry(id: Int, bytes: Long = 0) =
        NetworkLogEntry(id.toString(), 0, "POST", "https://example.com", requestBodyBytes = bytes)

    @Test fun countAndDiskBudgetKeepNewestWhole() {
        assertEquals((0 until 50).map { entry(it) }, trimNetworkLogs((0 until 60).map { entry(it) }))
        val half = MaxRequestCacheBytes / 2
        assertEquals(2, trimNetworkLogs((0 until 6).map { entry(it, half) }).size)
        val big = entry(0, MaxRequestCacheBytes + 1)
        assertEquals(listOf(big), trimNetworkLogs(listOf(big, entry(1))))
    }

    @Test fun evictionAndClearReleaseFiles() {
        val store = NetworkLogStore(cache)
        repeat(51) { id ->
            val bytes = store.capture(id.toString()) { it.writeText("body $id") }
            store.append(entry(id, bytes))
        }
        assertEquals(50, cache.listFiles()!!.size)
        assertFalse(cache.resolve("0.body").exists())
        store.openRequestBody("50").bufferedReader().use { assertEquals("body 50", it.readText()) }
        store.clear()
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun responseGrowthEnforcesMemoryBudget() {
        val store = NetworkLogStore(cache)
        val response = "x".repeat(NetworkLogEntry.RESPONSE_BODY_MAX_CHARS)
        repeat(17) { store.append(entry(it).copy(requestBodyBytes = null)) }
        for (id in 16 downTo 0) store.update(id.toString()) { it.copy(responseBody = response) }
        assertTrue(store.entries.value.sumOf { it.responseBody?.length ?: 0 } <= MaxResponseChars)
        assertEquals("16", store.entries.value.first().id)
    }

    @Test fun wireHeadersInterceptorCapturesOkHttpAddedHeaders() {
        val store = NetworkLogStore(cache)
        val debug = NetworkDebugInterceptor(store)
        val client = OkHttpClient.Builder()
            .addInterceptor(debug)
            .addNetworkInterceptor(debug.wireHeadersInterceptor)
            .build()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val responder = thread {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                    socket.getOutputStream().flush()
                }
            }
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/v1/test")
                .addHeader("Authorization", "Bearer sk-1234567890abcd")
                .post("""{"ok":true}""".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            responder.join(3_000)
        }
        val headers = store.entries.value.single().requestHeaders.mapKeys { it.key.lowercase() }
        assertEquals("Bearer ••••abcd", headers["authorization"])
        assertTrue(headers["user-agent"]?.startsWith("okhttp/") == true, "应捕获 OkHttp 自动附加的 User-Agent：$headers")
        assertTrue(headers.containsKey("host"), "应捕获 Host：$headers")
        assertEquals("gzip", headers["accept-encoding"])
        assertEquals("11", headers["content-length"])
    }
}
