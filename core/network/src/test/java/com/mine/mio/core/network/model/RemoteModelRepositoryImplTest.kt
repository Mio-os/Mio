package com.mine.mio.core.network.model

import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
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

// RemoteModelRepositoryImpl 正反例回归：非 2xx 错误统一走 HttpFailure.format、parseJson 绝不回显原始响应体
class RemoteModelRepositoryImplTest {

    private val provider = Provider(
        id = "p-mock",
        name = "MockLocal",
        type = ProviderType.OpenAI,
        baseUrl = "http://127.0.0.1:18080/v1",
        apiKey = "sk-test",
    )

    private fun repoWithResponse(code: Int, contentType: String, body: String): RemoteModelRepositoryImpl {
        val client = OkHttpClient.Builder()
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
        return RemoteModelRepositoryImpl.withClient(client)
    }

    @Test
    fun `反例：上游 HTTP 500 与 429 JSON 错误体转为中文可读文案且零裸 JSON`() {
        val repo500 = repoWithResponse(
            500,
            "application/json",
            """{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}""",
        )
        val ex500 = assertThrows(IllegalStateException::class.java) {
            runBlocking { repo500.listModels(provider, forceRefresh = true) }
        }
        assertEquals(
            "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models",
            ex500.message,
        )
        assertFalse("{" in ex500.message.orEmpty())
        assertFalse("mock_fault" in ex500.message.orEmpty())
        assertFalse("HTTP 500:" in ex500.message.orEmpty())

        val repo429 = repoWithResponse(
            429,
            "application/json",
            """{"error":{"message":"Injected Mock Rate Limit 429 on /v1/models","type":"rate_limit_error"}}""",
        )
        val ex429 = assertThrows(IllegalStateException::class.java) {
            runBlocking { repo429.listModels(provider, forceRefresh = true) }
        }
        assertEquals(
            "触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models",
            ex429.message,
        )
        assertFalse("{" in ex429.message.orEmpty())
        assertFalse("rate_limit_error" in ex429.message.orEmpty())
    }

    @Test
    fun `反例：上游无可读字段 JSON、截断 JSON、HTML 错误页与 200 非 JSON 均不泄漏原始响应体`() {
        val repoOpaque = repoWithResponse(500, "application/json", """{"error":{"type":"mock_fault","code":500}}""")
        val exOpaque = assertThrows(IllegalStateException::class.java) {
            runBlocking { repoOpaque.listModels(provider, forceRefresh = true) }
        }
        assertEquals("服务端错误（500）：服务暂时不可用，请稍后重试", exOpaque.message)

        val repoTruncated = repoWithResponse(502, "application/json", "{\"error\":{\"type\":\"big\"")
        val exTrunc = assertThrows(IllegalStateException::class.java) {
            runBlocking { repoTruncated.listModels(provider, forceRefresh = true) }
        }
        assertEquals("服务端错误（502）：服务暂时不可用，请稍后重试", exTrunc.message)

        val repoHtml = repoWithResponse(502, "text/html", "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
        val exHtml = assertThrows(IllegalStateException::class.java) {
            runBlocking { repoHtml.listModels(provider, forceRefresh = true) }
        }
        assertEquals("服务端错误（502）：服务暂时不可用，请稍后重试", exHtml.message)
        assertFalse("<" in exHtml.message.orEmpty())

        val repo200Html = repoWithResponse(200, "text/html", "<html><body>Sign in required secret-token</body></html>")
        val ex200Html = assertThrows(IllegalStateException::class.java) {
            runBlocking { repo200Html.listModels(provider, forceRefresh = true) }
        }
        val msg = ex200Html.message.orEmpty()
        assertTrue(msg.contains("模型列表返回内容格式异常"), "got: $msg")
        assertFalse("<html" in msg || "secret-token" in msg, "parseJson must not leak raw body: $msg")
    }

    @Test
    fun `正例：上游 200 返回标准模型目录 JSON 时正确解析模型列表`() = runBlocking {
        val repo = repoWithResponse(
            200,
            "application/json",
            """{"data":[{"id":"gpt-4o"},{"id":"text-embedding-3-small"}]}""",
        )
        val models = repo.listModels(provider, forceRefresh = true)
        assertEquals(2, models.size)
        assertEquals(listOf("gpt-4o", "text-embedding-3-small"), models.map { it.wireId })
    }

    @Test
    fun `反例：非空非法 baseUrl 在构建 OkHttp 请求前即被前置校验拦截`() {
        var intercepted = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                intercepted++
                chain.proceed(chain.request())
            }
            .build()
        val repo = RemoteModelRepositoryImpl.withClient(client)
        val badProvider = provider.copy(baseUrl = "not-a-valid-url")
        val ex = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.listModels(badProvider, forceRefresh = true) }
        }
        assertEquals("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址", ex.message)
        assertEquals(0, intercepted, "非法 URL 必须在调用 OkHttp 之前拦截")
    }

    @Test
    fun `正例边界：空 baseUrl 放行走协议默认地址，带首尾空白的合法 URL 正常请求`() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestedUrls += chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"data":[{"id":"gpt-4o"}]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val repo = RemoteModelRepositoryImpl.withClient(client)

        val blankResult = repo.listModels(provider.copy(baseUrl = "   "), forceRefresh = true)
        assertEquals(listOf("gpt-4o"), blankResult.map { it.wireId })
        assertEquals("https://api.openai.com/v1/models", requestedUrls.last())

        val trimmedResult = repo.listModels(provider.copy(baseUrl = "  http://127.0.0.1:18080/v1  "), forceRefresh = true)
        assertEquals(listOf("gpt-4o"), trimmedResult.map { it.wireId })
        assertEquals("http://127.0.0.1:18080/v1/models", requestedUrls.last())
    }

    @Test
    fun `正反例：远端模型类型推断对齐图像家族并严守 ProviderKind 允许边界`() = runBlocking {
        val payload = """{"data":[
            {"id":"gpt-image-1"},
            {"id":"dall-e-3"},
            {"id":"imagen-3.0-generate-002"},
            {"id":"flux-pro"},
            {"id":"text-embedding-3-small"},
            {"id":"bge-reranker-v2"},
            {"id":"gpt-4o-mini-tts"},
            {"id":"whisper-1"},
            {"id":"gpt-4o"}
        ]}"""
        val repo = repoWithResponse(200, "application/json", payload)

        // 通用 MODEL 提供商：图像/嵌入/重排精准定型，tts/whisper 不可越界归为 TTS/ASR
        val modelTypes = repo.listModels(provider.copy(kind = ProviderKind.MODEL), forceRefresh = true)
            .associate { it.wireId to it.type }
        assertEquals(ModelType.IMAGE, modelTypes["gpt-image-1"])
        assertEquals(ModelType.IMAGE, modelTypes["dall-e-3"])
        assertEquals(ModelType.IMAGE, modelTypes["imagen-3.0-generate-002"])
        assertEquals(ModelType.IMAGE, modelTypes["flux-pro"])
        assertEquals(ModelType.EMBEDDING, modelTypes["text-embedding-3-small"])
        assertEquals(ModelType.RERANK, modelTypes["bge-reranker-v2"])
        assertEquals(ModelType.CHAT, modelTypes["gpt-4o"])
        assertEquals(ModelType.CHAT, modelTypes["gpt-4o-mini-tts"])
        assertEquals(ModelType.CHAT, modelTypes["whisper-1"])

        // 语音 VOICE 提供商：仅允许 TTS/ASR，非语音模型安全回落 TTS
        val voiceTypes = repo.listModels(provider.copy(id = "p-voice", kind = ProviderKind.VOICE), forceRefresh = true)
            .associate { it.wireId to it.type }
        assertEquals(ModelType.TTS, voiceTypes["gpt-4o-mini-tts"])
        assertEquals(ModelType.ASR, voiceTypes["whisper-1"])
        assertEquals(ModelType.TTS, voiceTypes["gpt-image-1"])
        assertEquals(ModelType.TTS, voiceTypes["gpt-4o"])
    }

    @Test
    fun `正例：GeminiInteractions 拉取远端模型走 models 端点而非 interactions 并带 x-goog-api-key`() = runBlocking {
        var seenUrl: String? = null
        var seenGoogKey: String? = null
        var seenAuth: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenUrl = req.url.toString()
                seenGoogKey = req.header("x-goog-api-key")
                seenAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"models":[{"name":"models/gemini-2.5-pro","displayName":"Gemini 2.5 Pro","supportedGenerationMethods":["generateContent"]}]}"""
                            .toResponseBody("application/json".toMediaType()),
                    )
                    .build()
            }
            .build()
        val repo = RemoteModelRepositoryImpl.withClient(client)
        val gi = Provider(
            id = "p-gi",
            name = "GI",
            type = ProviderType.GeminiInteractions,
            baseUrl = "http://127.0.0.1:18080/v1",
            apiKey = "  sk-goog-1  ",
        )
        val models = repo.listModels(gi, forceRefresh = true)
        assertEquals(listOf("gemini-2.5-pro"), models.map { it.wireId })
        assertEquals("http://127.0.0.1:18080/v1/models?pageSize=100", seenUrl)
        assertEquals("sk-goog-1", seenGoogKey)
        assertEquals(null, seenAuth)
    }
}
