package com.mine.mio.core.network.debug

import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.model.ResponseBodyStatus
import com.mine.mio.core.network.http.HttpClients
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket

// 响应体三通管回归（真 TCP 假服务端）：整包/流式逐 chunk 落盘、多字节字符切断不花、半截仍落盘、闸关/二进制零抄
class ResponseCaptureTest {

    private fun client(store: NetworkLogStore, capture: Boolean, maxChars: Int = 500_000): HttpClients =
        HttpClients(NetworkDebugInterceptor(store, HttpCaptureGate(capture), maxChars))

    // 起一个假服务端：按 [chunks] 逐段写、每段 flush，写完留一小会再关
    private fun serve(
        server: ServerSocket,
        contentType: String?,
        chunks: List<ByteArray>,
        gapMs: Long = 30,
        status: String = "200 OK",
        onServed: () -> Unit = {},
    ): Thread = Thread {
        runCatching {
            server.accept().use { socket -> writeResponse(socket, contentType, chunks, gapMs, status) }
            onServed()
        }
    }.also { it.start() }

    private fun writeResponse(
        socket: Socket,
        contentType: String?,
        chunks: List<ByteArray>,
        gapMs: Long,
        status: String,
    ) {
        val out = socket.getOutputStream()
        val length = chunks.sumOf { it.size }
        val headers = buildString {
            append("HTTP/1.1 $status\r\n")
            if (contentType != null) append("Content-Type: $contentType\r\n")
            append("Content-Length: $length\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray())
        chunks.forEach { chunk ->
            out.write(chunk)
            out.flush()
            Thread.sleep(gapMs)
        }
        Thread.sleep(80)
    }

    private fun get(client: HttpClients, port: Int) =
        client.base.newCall(Request.Builder().url("http://127.0.0.1:$port/capture").build()).execute()

    private fun captured(store: NetworkLogStore) = runBlocking { store.entries.first() }.single()

    @Test
    fun `非流式 JSON 响应体整包落盘`() {
        val store = NetworkLogStore()
        val body = """{"ok":true,"text":"你好"}""".toByteArray()
        ServerSocket(0).use { server ->
            val thread = serve(server, "application/json", listOf(body))
            val text = get(client(store, capture = true), server.localPort).use { it.body!!.string() }
            thread.join(2_000)

            assertEquals(String(body), text, "下游读到的必须与原始字节一致")
            val entry = captured(store)
            assertEquals(String(body), entry.responseBody)
            assertEquals(body.size.toLong(), entry.responseBodyBytes)
            assertTrue(entry.responseBodyDone)
            assertFalse(entry.responseBodyTruncated)
        }
    }

    @Test
    fun `流式 SSE 逐 chunk 落盘_多字节字符被 TCP 切断也不花`() {
        val store = NetworkLogStore()
        val raw = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val bytes = raw.toByteArray()
        // 在第一个「你」的 UTF-8 三字节中间切开：包边界与字符边界毫无关系
        val cut = String(bytes, Charsets.UTF_8).indexOf('你').let { idx ->
            raw.substring(0, idx).toByteArray().size + 1
        }
        ServerSocket(0).use { server ->
            val thread = serve(
                server,
                "text/event-stream",
                listOf(bytes.copyOfRange(0, cut), bytes.copyOfRange(cut, bytes.size)),
            )
            get(client(store, capture = true), server.localPort).use { response ->
                val source = response.body!!.source()
                while (source.readUtf8Line() != null) Unit // 按行读完（与线上 SSE 消费同形态）
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(raw, entry.responseBody, "跨包切开的中文必须拼回原样")
            assertEquals(bytes.size.toLong(), entry.responseBodyBytes)
            assertTrue(entry.responseBodyDone)
            assertEquals(3, splitSseChunksForTest(entry.responseBody!!), "三个 SSE 帧")
        }
    }

    @Test
    fun `提前 close 半截响应仍落盘`() {
        val store = NetworkLogStore()
        val part1 = "data: 1\n\n"
        val part2 = "data: 2\n\ndata: 3\n\n"
        ServerSocket(0).use { server ->
            // 服务端分两段、中间留 300ms：客户端只拿第一段就 close，第二段永远到不了
            val thread = serve(
                server,
                "text/event-stream",
                listOf(part1.toByteArray(), part2.toByteArray()),
                gapMs = 300,
            )
            get(client(store, capture = true), server.localPort).use { response ->
                response.body!!.source().readUtf8Line()
            }
            thread.join(2_000)

            val entry = captured(store)
            assertNotNull(entry.responseBody)
            assertTrue(entry.responseBody!!.startsWith("data: 1"), "半截也必须看到已收内容")
            assertTrue(entry.responseBodyDone, "close 即收口")
            assertEquals(ResponseBodyStatus.CLOSED_EARLY, entry.responseBodyStatus, "提前 close 应标记 CLOSED_EARLY")
            assertTrue(entry.responseBody!!.length < part1.length + part2.length, "没到达的第二段不该凭空出现")
        }
    }

    @Test
    fun `闸关时不采集响应体但仍观察字节与终态`() {
        val store = NetworkLogStore()
        val payload = """{"a":1}""".toByteArray()
        ServerSocket(0).use { server ->
            val thread = serve(server, "application/json", listOf(payload))
            get(client(store, capture = false), server.localPort).use { it.body.string() }
            thread.join(2_000)

            val entry = captured(store)
            assertNull(entry.responseBody, "闸关时绝不复制或保存正文")
            assertEquals(payload.size.toLong(), entry.responseBodyBytes)
            assertTrue(entry.responseBodyDone)
            assertEquals(ResponseBodyStatus.EOF, entry.responseBodyStatus)
            assertNotNull(entry.lastByteAt)
        }
    }

    @Test
    fun `二进制响应不采集正文`() {
        val store = NetworkLogStore()
        val png = ByteArray(64) { it.toByte() }
        ServerSocket(0).use { server ->
            val thread = serve(server, "image/png", listOf(png))
            get(client(store, capture = true), server.localPort).use { it.body!!.bytes() }
            thread.join(2_000)

            val entry = captured(store)
            assertNull(entry.responseBody, "image/png 连 tee 都不该包")
            assertEquals(0L, entry.responseBodyBytes)
        }
    }

    @Test
    fun `非 2xx 错误体主动抄取_下游不读也有内容`() {
        val store = NetworkLogStore()
        val body = """{"error":{"message":"invalid api key"}}"""
        ServerSocket(0).use { server ->
            val thread = serve(
                server,
                "application/json",
                listOf(body.toByteArray()),
                status = "401 Unauthorized",
            )
            get(client(store, capture = true), server.localPort).use { response ->
                assertEquals(401, response.code)
                // 故意不读 body：模拟线上非 2xx 只看状态码走人的形态
            }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals(body, entry.responseBody)
            assertEquals(body.toByteArray().size.toLong(), entry.responseBodyBytes)
            assertTrue(entry.responseBodyDone)
        }
    }

    @Test
    fun `超上限只留前段_字节计数继续`() {
        val store = NetworkLogStore()
        val body = "0123456789abcdefghij".toByteArray() // 20 字节
        ServerSocket(0).use { server ->
            val thread = serve(server, "text/plain", listOf(body))
            get(client(store, capture = true, maxChars = 10), server.localPort).use { it.body!!.string() }
            thread.join(2_000)

            val entry = captured(store)
            assertEquals("0123456789", entry.responseBody)
            assertTrue(entry.responseBodyTruncated)
            assertEquals(20L, entry.responseBodyBytes, "截断后仍按实际到达字节计数")
        }
    }

    @Test
    fun `UTF8 安全前缀_只在切断处回退`() {
        val text = "a你"
        val bytes = text.toByteArray()
        assertEquals(bytes.size, safeUtf8PrefixLength(bytes, bytes.size), "完整序列不回退")
        assertEquals(1, safeUtf8PrefixLength(bytes, 2), "切在「你」中间回退到 1")
        assertEquals(1, safeUtf8PrefixLength(bytes, 3), "切在「你」第二字节回退到 1")
    }
}

// 测试内用的 SSE 帧计数（只数帧边界，不引 feature 模块）
private fun splitSseChunksForTest(raw: String): Int =
    raw.split("\n\n").count { it.isNotBlank() }