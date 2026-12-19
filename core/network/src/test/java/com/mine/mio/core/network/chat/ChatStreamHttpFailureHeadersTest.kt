package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress

// 非 2xx HTTP 头与有界错误体提取回归：529 x-should-retry（含多头与逗号折叠 veto-wins）/ 429 enforced_spend_limit_reached / Retry-After trim 与溢出封顶 / 8KB 上限。
class ChatStreamHttpFailureHeadersTest {

    private val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))

    private fun collectFailure(
        statusCode: Int,
        headers: List<Pair<String, String>> = emptyList(),
        body: String = "",
    ): ChatStreamEvent.Failed {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.use { bodyStream -> bodyStream.readBytes() }
                headers.forEach { (k, v) -> it.responseHeaders.add(k, v) }
                val bytes = body.toByteArray(Charsets.UTF_8)
                it.responseHeaders.add("Content-Type", "application/json")
                val len = if (bytes.isEmpty()) -1L else bytes.size.toLong()
                it.sendResponseHeaders(statusCode, len)
                if (bytes.isNotEmpty()) it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val events = mutableListOf<ChatStreamEvent>()
            val req = ChatStreamRequest(
                messages = listOf(PromptMessage("user", listOf("hi"))),
                modelId = "claude-sonnet-4-6",
                provider = Provider(
                    id = "p-http-err",
                    name = "local",
                    type = ProviderType.Claude,
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    apiKey = "sk-ant-test",
                ),
            )
            runBlocking { repo.stream(req).collect { events += it } }
            return events.filterIsInstance<ChatStreamEvent.Failed>().single()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `HTTP 529 提取 shouldRetry false 与带空格 Retry-After 并保留原中文 UI 文案`() {
        val failed = collectFailure(
            statusCode = 529,
            headers = listOf(
                "x-should-retry" to " false ",
                "Retry-After" to " 7 ",
            ),
            body = """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
        )
        assertEquals(529, failed.statusCode)
        assertEquals(false, failed.shouldRetry)
        assertEquals(7_000L, failed.retryAfterMs)
        assertEquals(httpFailureMessage(529), failed.message)
        assertTrue(failed.errorBody.orEmpty().contains("overloaded_error"))
    }

    @Test
    fun `HTTP 429 保留 enforced_spend_limit_reached 错误体与 shouldRetry true`() {
        val failed = collectFailure(
            statusCode = 429,
            headers = listOf(
                "x-should-retry" to "TRUE",
                "Retry-After" to "12",
            ),
            body = """{"type":"error","error":{"type":"enforced_spend_limit_reached","message":"Spend limit hit"}}""",
        )
        assertEquals(429, failed.statusCode)
        assertEquals(true, failed.shouldRetry)
        assertEquals(12_000L, failed.retryAfterMs)
        assertEquals(httpFailureMessage(429), failed.message)
        assertTrue(failed.errorBody.orEmpty().contains("enforced_spend_limit_reached"))
    }

    @Test
    fun `多条及逗号折叠 x-should-retry 头严格遵循 false 一票否决`() {
        val cases = listOf(
            listOf("x-should-retry" to "false", "x-should-retry" to "true"),
            listOf("x-should-retry" to "true", "x-should-retry" to "false"),
            listOf("x-should-retry" to "false", "x-should-retry" to "maybe"),
            listOf("x-should-retry" to "true, false"),
        )
        for (hdrs in cases) {
            val failed = collectFailure(
                statusCode = 529,
                headers = hdrs,
                body = """{"error":{"type":"overloaded_error"}}""",
            )
            assertEquals(false, failed.shouldRetry, "veto-wins failed for headers=$hdrs")
        }
    }

    @Test
    fun `畸形重试头安全降级为 null、超大 Retry-After 安全封顶且超大错误体严格截断在 8KB 以内`() {
        val hugeBody = "x".repeat(20_000)
        val failed = collectFailure(
            statusCode = 500,
            headers = listOf(
                "x-should-retry" to "maybe",
                "Retry-After" to "-5",
            ),
            body = hugeBody,
        )
        assertEquals(500, failed.statusCode)
        assertNull(failed.shouldRetry)
        assertNull(failed.retryAfterMs)
        assertTrue((failed.errorBody?.length ?: 0) in 1..8192)

        val hugeRetryAfter = collectFailure(
            statusCode = 429,
            headers = listOf("Retry-After" to Long.MAX_VALUE.toString()),
            body = """{"error":{"message":"slow down"}}""",
        )
        assertEquals(86_400L * 365L * 1000L, hugeRetryAfter.retryAfterMs)
    }

    @Test
    fun `头解析纯函数覆盖多值折叠、边界值与脏输入`() {
        assertEquals(true, parseShouldRetryHeader(listOf("true")))
        assertEquals(true, parseShouldRetryHeader(listOf(" TRUE ")))
        assertEquals(true, parseShouldRetryHeader(listOf("maybe", "true")))
        assertEquals(false, parseShouldRetryHeader(listOf("false")))
        assertEquals(false, parseShouldRetryHeader(listOf(" False ")))
        assertEquals(false, parseShouldRetryHeader(listOf("false", "true")))
        assertEquals(false, parseShouldRetryHeader(listOf("true", "false")))
        assertEquals(false, parseShouldRetryHeader(listOf("false", "maybe")))
        assertEquals(false, parseShouldRetryHeader(listOf("true, false")))
        assertNull(parseShouldRetryHeader(emptyList()))
        assertNull(parseShouldRetryHeader(listOf("")))
        assertNull(parseShouldRetryHeader(listOf("1")))

        assertEquals(5_000L, parseRetryAfterMs(" 5 "))
        assertEquals(0L, parseRetryAfterMs("0"))
        assertEquals(86_400L * 365L * 1000L, parseRetryAfterMs(Long.MAX_VALUE.toString()))
        assertNull(parseRetryAfterMs("-1"))
        assertNull(parseRetryAfterMs("not-a-number"))
        assertNull(parseRetryAfterMs(null))
    }
}
