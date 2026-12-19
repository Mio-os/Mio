package com.mine.mio.core.network.embedding

import com.mine.mio.core.domain.repository.EmbeddingInputType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

// Google Gemini :batchEmbedContents 真实本地 HTTP 正反例回归（对齐 Rust mio-llm embeddings.rs）
class GoogleEmbeddingTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient()
    private val repo = EmbeddingRepositoryImpl.withClient(client)

    private data class CapturedRequest(
        val method: String,
        val path: String,
        val apiKeyHeader: String?,
        val authHeader: String?,
        val body: String,
    )

    private fun withServer(
        statusCode: Int,
        responseBody: String,
        block: (baseUrl: String, captured: AtomicReference<CapturedRequest?>) -> Unit,
    ) {
        val captured = AtomicReference<CapturedRequest?>(null)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val reqBody = it.requestBody.bufferedReader(Charsets.UTF_8).readText()
                captured.set(
                    CapturedRequest(
                        method = it.requestMethod,
                        path = it.requestURI.rawPath,
                        apiKeyHeader = it.requestHeaders.getFirst("x-goog-api-key"),
                        authHeader = it.requestHeaders.getFirst("Authorization"),
                        body = reqBody,
                    ),
                )
                val bytes = responseBody.toByteArray(Charsets.UTF_8)
                it.responseHeaders.add("Content-Type", "application/json")
                val len = if (bytes.isEmpty()) -1L else bytes.size.toLong()
                it.sendResponseHeaders(statusCode, len)
                if (bytes.isNotEmpty()) it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/v1beta", captured)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `正例：Google batchEmbedContents 携带 x-goog-api-key、taskType 与 outputDimensionality 并解码向量`() {
        val responseJson = """{"embeddings":[{"values":[0.125,-0.5,1.0]},{"values":[0.75,0.25,-0.125]}]}"""
        withServer(200, responseJson) { baseUrl, captured ->
            val provider = Provider(
                id = "p-google",
                name = "Gemini",
                type = ProviderType.Google,
                baseUrl = baseUrl,
                apiKey = "  sk-google-secret  ",
            )
            val vectors = runBlocking {
                repo.embed(
                    provider = provider,
                    modelName = "text-embedding-004",
                    texts = listOf("first doc", "second doc"),
                    dimensions = 768,
                    inputType = EmbeddingInputType.PASSAGE,
                )
            }

            assertEquals(2, vectors.size)
            assertArrayEquals(floatArrayOf(0.125f, -0.5f, 1.0f), vectors[0], 1e-6f)
            assertArrayEquals(floatArrayOf(0.75f, 0.25f, -0.125f), vectors[1], 1e-6f)

            val req = captured.get()!!
            assertEquals("POST", req.method)
            assertEquals("/v1beta/models/text-embedding-004:batchEmbedContents", req.path)
            assertEquals("sk-google-secret", req.apiKeyHeader)
            assertNull(req.authHeader, "Google 请求不得携带 OpenAI Bearer Authorization")

            val reqJson = json.parseToJsonElement(req.body).jsonObject
            val requests = reqJson.getValue("requests").jsonArray
            assertEquals(2, requests.size)
            val first = requests[0].jsonObject
            assertEquals("models/text-embedding-004", first.getValue("model").jsonPrimitive.content)
            assertEquals(768, first.getValue("outputDimensionality").jsonPrimitive.int)
            assertEquals("RETRIEVAL_DOCUMENT", first.getValue("taskType").jsonPrimitive.content)
            assertEquals(
                "first doc",
                first.getValue("content").jsonObject.getValue("parts").jsonArray[0].jsonObject.getValue("text").jsonPrimitive.content,
            )
        }
    }

    @Test
    fun `正例：models 前缀不重复拼接，QUERY 映射 RETRIEVAL_QUERY，非正维度省略 outputDimensionality`() {
        val responseJson = """{"embeddings":[{"values":[0.5,0.5]}]}"""
        withServer(200, responseJson) { baseUrl, captured ->
            val provider = Provider(
                id = "p-google",
                name = "Gemini",
                type = ProviderType.Google,
                baseUrl = baseUrl,
                apiKey = "key-q",
            )
            val vectors = runBlocking {
                repo.embed(
                    provider = provider,
                    modelName = "models/gemini-embedding-001",
                    texts = listOf("search query"),
                    dimensions = 0,
                    inputType = EmbeddingInputType.QUERY,
                )
            }
            assertEquals(1, vectors.size)
            assertArrayEquals(floatArrayOf(0.5f, 0.5f), vectors[0], 1e-6f)

            val req = captured.get()!!
            assertEquals("/v1beta/models/gemini-embedding-001:batchEmbedContents", req.path)
            val item = json.parseToJsonElement(req.body).jsonObject.getValue("requests").jsonArray.single().jsonObject
            assertEquals("models/gemini-embedding-001", item.getValue("model").jsonPrimitive.content)
            assertEquals("RETRIEVAL_QUERY", item.getValue("taskType").jsonPrimitive.content)
            assertFalse(item.containsKey("outputDimensionality"), "dimensions=0 不得发送 outputDimensionality")
        }
    }

    @Test
    fun `反例：Google 返回向量数量与输入不匹配时报错`() {
        withServer(200, """{"embeddings":[{"values":[0.1,0.2]}]}""") { baseUrl, _ ->
            val provider = Provider("p-g", "Gemini", ProviderType.Google, baseUrl = baseUrl, apiKey = "k")
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.embed(provider, "text-embedding-004", listOf("a", "b")) }
            }
            assertTrue(ex.message.orEmpty().contains("不一致"), "got: ${ex.message}")
        }
    }

    @Test
    fun `反例：Google 返回空向量或非数字元素时报错`() {
        withServer(200, """{"embeddings":[{"values":[]}]}""") { baseUrl, _ ->
            val provider = Provider("p-g", "Gemini", ProviderType.Google, baseUrl = baseUrl, apiKey = "k")
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.embed(provider, "text-embedding-004", listOf("a")) }
            }
            assertTrue(ex.message.orEmpty().contains("空向量"), "got: ${ex.message}")
        }

        withServer(200, """{"embeddings":[{"values":["not-a-number"]}]}""") { baseUrl, _ ->
            val provider = Provider("p-g", "Gemini", ProviderType.Google, baseUrl = baseUrl, apiKey = "k")
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.embed(provider, "text-embedding-004", listOf("a")) }
            }
            assertTrue(ex.message.orEmpty().contains("非数字"), "got: ${ex.message}")
        }
    }

    @Test
    fun `反例：Google 非 2xx HTTP 错误经 HttpFailure 格式化且不泄漏裸 JSON`() {
        withServer(403, """{"error":{"code":403,"message":"API key not valid","status":"PERMISSION_DENIED"}}""") { baseUrl, _ ->
            val provider = Provider("p-g", "Gemini", ProviderType.Google, baseUrl = baseUrl, apiKey = "bad")
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.embed(provider, "text-embedding-004", listOf("a")) }
            }
            val msg = ex.message.orEmpty()
            assertTrue(msg.contains("无访问权限（403）") && msg.contains("API key not valid"), "got: $msg")
            assertFalse("{" in msg || "PERMISSION_DENIED" in msg, "must not leak raw JSON: $msg")
        }
    }

    @Test
    fun `反例：不支持的提供商类型 Claude 与 OpenAIResponses 明确拒绝`() {
        for (unsupported in listOf(ProviderType.Claude, ProviderType.OpenAIResponses)) {
            val provider = Provider("p-u", unsupported.name, unsupported, apiKey = "k")
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.embed(provider, "m-1", listOf("a")) }
            }
            assertTrue(ex.message.orEmpty().contains(unsupported.name), "got: ${ex.message}")
        }
    }

    @Test
    fun `正例：GeminiInteractions 同样路由至 embedGemini 并携带 x-goog-api-key`() {
        val responseJson = """{"embeddings":[{"values":[0.2,0.8]}]}"""
        withServer(200, responseJson) { baseUrl, captured ->
            val provider = Provider(
                id = "p-gi-emb",
                name = "Gemini Interactions",
                type = ProviderType.GeminiInteractions,
                baseUrl = baseUrl,
                apiKey = "  sk-gi-key  ",
            )
            val vectors = runBlocking {
                repo.embed(
                    provider = provider,
                    modelName = "text-embedding-004",
                    texts = listOf("interactions doc"),
                    dimensions = 512,
                    inputType = EmbeddingInputType.QUERY,
                )
            }
            assertEquals(1, vectors.size)
            assertArrayEquals(floatArrayOf(0.2f, 0.8f), vectors[0], 1e-6f)
            val req = captured.get()!!
            assertEquals("/v1beta/models/text-embedding-004:batchEmbedContents", req.path)
            assertEquals("sk-gi-key", req.apiKeyHeader)
            assertNull(req.authHeader)
        }
    }

    @Test
    fun `反例：Google 空白模型名或裸 models 前缀在发包前快速失败`() {
        withServer(200, """{"embeddings":[{"values":[0.1]}]}""") { baseUrl, captured ->
            val provider = Provider("p-g", "Gemini", ProviderType.Google, baseUrl = baseUrl, apiKey = "k")
            for (badModel in listOf("", "   ", "models/", "  models/  ")) {
                val ex = assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { repo.embed(provider, badModel, listOf("hello")) }
                }
                assertTrue(ex.message.orEmpty().contains("模型 ID"), "badModel='$badModel', got: ${ex.message}")
            }
            assertNull(captured.get(), "非法模型名不得发起任何 HTTP 请求")
        }
    }

    @Test
    fun `正例：尾斜杠 baseUrl 不产生双斜杠且 inputType 为 null 时省略 taskType`() {
        withServer(200, """{"embeddings":[{"values":[0.25,0.75]}]}""") { baseUrl, captured ->
            val provider = Provider(
                id = "p-google-slash",
                name = "Gemini",
                type = ProviderType.Google,
                baseUrl = "$baseUrl/",
                apiKey = "key-null-type",
            )
            val vectors = runBlocking {
                repo.embed(
                    provider = provider,
                    modelName = "text-embedding-004",
                    texts = listOf("plain text"),
                    dimensions = null,
                    inputType = null,
                )
            }
            assertEquals(1, vectors.size)
            assertArrayEquals(floatArrayOf(0.25f, 0.75f), vectors[0], 1e-6f)

            val req = captured.get()!!
            assertEquals("/v1beta/models/text-embedding-004:batchEmbedContents", req.path)
            assertFalse("//" in req.path, "path must not contain double slash: ${req.path}")
            val item = json.parseToJsonElement(req.body).jsonObject.getValue("requests").jsonArray.single().jsonObject
            assertFalse(item.containsKey("taskType"), "inputType=null 不得发送 taskType")
            assertFalse(item.containsKey("outputDimensionality"), "dimensions=null 不得发送 outputDimensionality")
        }
    }
}
