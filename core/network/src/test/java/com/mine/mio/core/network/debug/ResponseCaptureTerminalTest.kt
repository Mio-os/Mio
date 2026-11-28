package com.mine.mio.core.network.debug

import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.model.ResponseBodyStatus
import com.mine.mio.core.network.http.HttpClients
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ServerSocket

// Step 0-A 响应体元数据终态回归：200 后流中读异常、闸关无正文抄取仍记终态、主动 cancel 与来源记录。
class ResponseCaptureTerminalTest {

    private fun client(store: NetworkLogStore, capture: Boolean): HttpClients =
        HttpClients(NetworkDebugInterceptor(store, HttpCaptureGate(capture)))

    private fun get(client: HttpClients, port: Int) =
        client.base.newCall(Request.Builder().url("http://127.0.0.1:$port/capture").build()).execute()

    private fun captured(store: NetworkLogStore) = runBlocking { store.entries.first() }.single()

    private fun serveTruncated200(server: ServerSocket, declaredLength: Int, partialPayload: String): Thread =
        Thread {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = socket.getOutputStream()
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                        "Content-Length: $declaredLength\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray())
                    out.write(partialPayload.toByteArray())
                    out.flush()
                    Thread.sleep(30)
                }
            }
        }.also { it.start() }

    @Test
    fun `HTTP 200 后流中读异常保留 200 且首次 FAILED 不被 close 覆盖`() {
        val store = NetworkLogStore()
        ServerSocket(0).use { server ->
            val thread = serveTruncated200(server, declaredLength = 100, partialPayload = "data: ")
            assertThrows(IOException::class.java) {
                get(client(store, capture = true), server.localPort).use { response ->
                    assertEquals(200, response.code)
                    response.body.string()
                }
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(200, entry.responseCode, "读体异常不得抹去已收到的 200 状态码")
            assertEquals(ResponseBodyStatus.FAILED, entry.responseBodyStatus, "use() 触发的 close 不得覆盖 FAILED")
            assertNotNull(entry.responseBodyError)
            assertTrue(entry.responseBodyDone)
            assertEquals(6L, entry.responseBodyBytes)
            assertNotNull(entry.lastByteAt)
        }
    }

    @Test
    fun `闸关时 HTTP 200 读体失败仍记录 FAILED 且不保存正文`() {
        val store = NetworkLogStore()
        ServerSocket(0).use { server ->
            val thread = serveTruncated200(server, declaredLength = 80, partialPayload = "hello")
            assertThrows(IOException::class.java) {
                get(client(store, capture = false), server.localPort).use { it.body.string() }
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(200, entry.responseCode)
            assertNull(entry.responseBody)
            assertEquals(ResponseBodyStatus.FAILED, entry.responseBodyStatus)
            assertNotNull(entry.responseBodyError)
            assertEquals(5L, entry.responseBodyBytes)
        }
    }

    @Test
    fun `主动 cancel 记录 CANCELLED 与来源`() {
        val store = NetworkLogStore()
        ServerSocket(0).use { server ->
            val thread = Thread {
                runCatching {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = socket.getOutputStream()
                        val part1 = "data: 1\n\n".toByteArray()
                        val part2 = "data: 2\n\n".toByteArray()
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                            "Content-Length: ${part1.size + part2.size}\r\nConnection: close\r\n\r\n"
                        out.write(header.toByteArray())
                        out.write(part1)
                        out.flush()
                        Thread.sleep(500)
                        out.write(part2)
                        out.flush()
                    }
                }
            }.also { it.start() }

            val call = client(store, capture = false).base.newCall(
                Request.Builder().url("http://127.0.0.1:${server.localPort}/cancel").build(),
            )
            call.execute().use { response ->
                response.body.source().readUtf8Line()
                call.cancel()
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(ResponseBodyStatus.CANCELLED, entry.responseBodyStatus)
            assertEquals("okhttp-call-cancel", entry.cancelSource)
        }
    }

    @Test
    fun `R12_非2xx响应在闸关时读取结束也写入EOF终态且不复制正文`() {
        val store = NetworkLogStore()
        ServerSocket(0).use { server ->
            val thread = Thread {
                runCatching {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val payload = """{"error":"upstream"}""".toByteArray()
                        val header = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: application/json\r\n" +
                            "Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(header.toByteArray())
                        socket.getOutputStream().write(payload)
                        socket.getOutputStream().flush()
                    }
                }
            }.also { it.start() }

            get(client(store, capture = false), server.localPort).use { response ->
                assertEquals(502, response.code)
                response.body.string()
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(502, entry.responseCode)
            assertNull(entry.responseBody)
            assertEquals(ResponseBodyStatus.EOF, entry.responseBodyStatus)
            assertTrue(entry.responseBodyDone)
            assertNotNull(entry.lastByteAt)
        }
    }
}
