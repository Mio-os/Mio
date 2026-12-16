package com.mine.mio.core.network.embedding

import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// EmbeddingRepositoryImpl / RerankRepositoryImpl 正反例回归：非 2xx 走 HttpFailure.format、200 非 JSON 绝不回显原始响应体
class EmbeddingAndRerankErrorTest {

    private val provider = Provider(
        id = "p-mock",
        name = "MockLocal",
        type = ProviderType.OpenAI,
        baseUrl = "http://127.0.0.1:18080/v1",
        apiKey = "sk-test",
    )

    private fun mockClient(code: Int, contentType: String, body: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "Error")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()

    @Test
    fun `反例：嵌入接口上游 500 裸 JSON 与 200 HTML 不泄漏原始报文`() {
        val repo500 = EmbeddingRepositoryImpl.withClient(
            mockClient(
                500,
                "application/json",
                """{"error":{"message":"Injected Embed 500","type":"mock_fault"}}""",
            ),
        )
        val ex500 = assertThrows(IllegalStateException::class.java) {
            runBlocking { repo500.embed(provider, "embed-v1", listOf("hello")) }
        }
        assertEquals(
            "嵌入：服务端错误（500）：服务暂时不可用，请稍后重试：Injected Embed 500",
            ex500.message,
        )
        assertFalse("{" in ex500.message.orEmpty() || "mock_fault" in ex500.message.orEmpty())

        val repoHtml = EmbeddingRepositoryImpl.withClient(
            mockClient(200, "text/html", "<html><body>Login secret-token</body></html>"),
        )
        val exHtml = assertThrows(IllegalStateException::class.java) {
            runBlocking { repoHtml.embed(provider, "embed-v1", listOf("hello")) }
        }
        val msg = exHtml.message.orEmpty()
        assertTrue(msg.contains("嵌入 返回内容格式异常"), "got: $msg")
        assertFalse("<html" in msg || "secret-token" in msg, "must not leak raw body: $msg")
    }

    @Test
    fun `反例：精排接口上游 429 裸 JSON 与无可读字段 JSON 不泄漏原始报文`() {
        val repo429 = RerankRepositoryImpl.withClient(
            mockClient(
                429,
                "application/json",
                """{"error":{"message":"Injected Rerank 429","type":"rate_limit_error"}}""",
            ),
        )
        val ex429 = assertThrows(IllegalStateException::class.java) {
            runBlocking { repo429.rerank(provider, "rerank-v1", "q", listOf("doc1"), 1) }
        }
        assertEquals(
            "排序：触发限流（429）：请求过频或余额不足，请稍后重试：Injected Rerank 429",
            ex429.message,
        )
        assertFalse("{" in ex429.message.orEmpty() || "rate_limit_error" in ex429.message.orEmpty())

        val repoOpaque = RerankRepositoryImpl.withClient(
            mockClient(502, "application/json", """{"error":{"type":"mock_fault"}}"""),
        )
        val exOpaque = assertThrows(IllegalStateException::class.java) {
            runBlocking { repoOpaque.rerank(provider, "rerank-v1", "q", listOf("doc1"), 1) }
        }
        assertEquals("排序：服务端错误（502）：服务暂时不可用，请稍后重试", exOpaque.message)
        assertFalse("{" in exOpaque.message.orEmpty())
    }

    @Test
    fun `正例：嵌入与精排 200 标准 JSON 正常解析`() = runBlocking {
        val embedRepo = EmbeddingRepositoryImpl.withClient(
            mockClient(200, "application/json", """{"data":[{"index":0,"embedding":[0.25,0.75]}]}"""),
        )
        val vecs = embedRepo.embed(provider, "embed-v1", listOf("hello"))
        assertEquals(1, vecs.size)
        assertEquals(0.25f, vecs[0][0])

        val rerankRepo = RerankRepositoryImpl.withClient(
            mockClient(200, "application/json", """{"results":[{"index":0,"relevance_score":0.95}]}"""),
        )
        val hits = rerankRepo.rerank(provider, "rerank-v1", "q", listOf("doc1"), 1)
        assertEquals(1, hits.size)
        assertEquals(0.95f, hits[0].relevanceScore)
    }
}
