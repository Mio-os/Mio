package com.mine.mio.core.network.imagegen.advanced

import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.model.generation.*
import com.mine.mio.core.model.generation.AdvancedImageProtocol.*
import com.mine.mio.core.network.debug.*
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.OutboundUrlGuard
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

class AdvancedImageRouterTest {
    @TempDir lateinit var cache: File
    private val bytes = Base64.getDecoder().decode(samplePng)
    private val http = HttpClients(NetworkDebugInterceptor(NetworkLogStore()))
    private val prompt = "绘制\n\"猫\" 🎨"
    private val inline = """{"data":[{"b64_json":"$samplePng"}]}"""
    private fun qwen(url: String) = """{"output":{"choices":[{"message":{"content":[{"text":"skip"},{"image":"$url"}]}}]}}"""
    private fun gemini() = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$samplePng"}}]}}]}"""
    private suspend fun generate(protocol: AdvancedImageProtocol, base: String, ratio: String = "1:1", trusted: Boolean = false): ByteArray {
        val client = privateImageClient(http).newBuilder().apply { if (trusted) {
            val (context, trust) = ImageTestServer.tls; sslSocketFactory(context.socketFactory, trust)
        } }.build()
        val router = AdvancedImageRouter(
            gemini = GeminiImageAdapter(http, cache),
            client = client,
            cache = cache,
            // 测试使用本机 127.0.0.1 模拟外部 HTTPS CDN；默认生产构造严格使用 OutboundUrlGuard::checkUrl（见 OutboundUrlGuardTest）
            urlValidator = { url, origin -> if (url.host == "127.0.0.1") null else OutboundUrlGuard.checkUrl(url, origin) },
        )
        val profile = AdvancedImageProfile("id", "same", "$base/private/v1", "wire", ratio, protocol)
        return router.consume(AdvancedImageAccess(profile, "private-key"), prompt, ratio) { image ->
            ByteArrayOutputStream().also { image.writeTo(it) }.toByteArray()
        }
    }

    @TestFactory fun wireContracts() = AdvancedImageProtocol.entries.filterNot { it == COMFYUI }.flatMap { protocol -> protocol.formats.map { (ratio, size) ->
        DynamicTest.dynamicTest("$protocol $ratio") {
            val calls = CopyOnWriteArrayList<Triple<String, String?, String>>()
            val downloads = CopyOnWriteArrayList<Pair<String?, String?>>()
            ImageTestServer(true) { req ->
                downloads += req.requestHeaders.getFirst("Authorization") to req.requestHeaders.getFirst("x-goog-api-key")
                if (req.requestURI.path == "/redirect") { req.responseHeaders.set("Location", "/image"); req.reply(302, byteArrayOf()) }
                else req.reply(200, bytes)
            }.use { cdn ->
                val fromUrl = protocol == DASHSCOPE_QWEN_IMAGE || protocol == OPENAI_IMAGES && ratio == "1:1"
                val reply = when { protocol == GEMINI -> gemini(); protocol == DASHSCOPE_QWEN_IMAGE -> qwen("${cdn.url}/redirect")
                    fromUrl -> """{"data":[{"url":"${cdn.url}/redirect"}]}"""; else -> inline }
                ImageTestServer { req ->
                    calls += Triple(req.requestURI.path, req.requestHeaders.getFirst(if (protocol == GEMINI) "x-goog-api-key" else "Authorization"), req.requestBody.reader().readText())
                    req.reply(200, reply.toByteArray())
                }.use { api -> assertArrayEquals(bytes, runBlocking { generate(protocol, api.url, ratio, true) }) }
                assertEquals(1, javax.imageio.ImageIO.read(bytes.inputStream()).width)
                val (path, key, body) = calls.single(); val json = Json.parseToJsonElement(body).jsonObject
                assertEquals(if (protocol == GEMINI) "private-key" else "Bearer private-key", key)
                val suffix = when (protocol) { GEMINI -> "models/wire:generateContent"; DASHSCOPE_QWEN_IMAGE -> "services/aigc/multimodal-generation/generation"; else -> "images/generations" }
                assertEquals("/private/v1/$suffix", path)
                when (protocol) {
                    COMFYUI -> error("covered by ComfyFlowTest")
                    GEMINI -> assertEquals(geminiImageBody(prompt, ratio), json)
                    DASHSCOPE_QWEN_IMAGE -> {
                        assertEquals(setOf("model", "input", "parameters"), json.keys)
                        val message = json.getValue("input").jsonObject.getValue("messages").jsonArray.single().jsonObject
                        assertEquals("user", message.getValue("role").jsonPrimitive.content)
                        assertEquals(prompt, message.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
                        assertEquals(size, json.getValue("parameters").jsonObject.getValue("size").jsonPrimitive.content)
                    }
                    OPENAI_IMAGES, ARK_SEEDREAM -> {
                        val expected = buildJsonObject { put("model", "wire"); put("prompt", prompt); put("size", size)
                            if (protocol == ARK_SEEDREAM) put("response_format", "b64_json") }
                        assertEquals(expected, json)
                    }
                }
                assertEquals(if (fromUrl) listOf(null to null, null to null) else emptyList(), downloads)
                assertTrue(cache.list().orEmpty().isEmpty())
            }
        }
    } }

    @TestFactory fun errorsDoNotDeliverRetryOrDisclose() = AdvancedImageProtocol.entries.filterNot { it == COMFYUI }.flatMap { protocol ->
        (listOf(302, 401, 403, 408, 429, 500, 503).map { it to "private-key" } + listOf("{}", "{", "{\"output\":{\"task_id\":\"t\"}}",
            """{"data":[{"b64_json":"aA=="}]}""", """{"data":[{"b64_json":"%"}]}""", """{"data":[{"error":{"message":"private-key"}}]}""",
            """{"code":"bad","message":"private-key"}""").map { 200 to it }).mapIndexed { index, (code, body) ->
            DynamicTest.dynamicTest("$protocol error $index") {
                val hits = java.util.concurrent.atomic.AtomicInteger()
                ImageTestServer { req -> hits.incrementAndGet(); req.responseHeaders.set("Location", "/unused"); req.reply(code, body.toByteArray()) }.use {
                    val failure = runCatching { runBlocking { generate(protocol, it.url) } }.exceptionOrNull()
                    assertNotNull(failure); assertFalse(failure!!.message.orEmpty().contains("private-key")); assertEquals(1, hits.get())
                    assertTrue(cache.list().orEmpty().isEmpty())
                }
            }
        }
    }

    @Test fun customRequestPathsAreHonored() {
        val customRoutes = CopyOnWriteArrayList<String>()
        ImageTestServer { req ->
            customRoutes += req.requestURI.path
            val body = if (req.requestURI.path.contains("generateContent")) gemini() else inline
            req.reply(200, body.toByteArray())
        }.use { api ->
            val router = AdvancedImageRouter(GeminiImageAdapter(http, cache), privateImageClient(http), cache)
            val openAi = AdvancedImageProfile("1", "OpenAI", "${api.url}/gateway", "wire", "1:1", OPENAI_IMAGES, path = "/custom/draw")
            val gem = AdvancedImageProfile("2", "Gemini", "${api.url}/gateway", "wire", "1:1", GEMINI, path = "/v2/models/{model}:generateContent")
            runBlocking {
                router.consume(AdvancedImageAccess(openAi, "k"), prompt, "1:1") { image -> ByteArrayOutputStream().also { image.writeTo(it) } }
                router.consume(AdvancedImageAccess(gem, "k"), prompt, "1:1") { image -> ByteArrayOutputStream().also { image.writeTo(it) } }
            }
        }
        assertEquals(
            listOf("/gateway/custom/draw", "/gateway/v2/models/wire:generateContent"),
            customRoutes,
        )
    }

    @Test fun rejectsExpiredAndOversizedDownloads() {
        for (status in listOf(403, 200)) ImageTestServer(true) { req ->
            if (status == 403) req.reply(status, byteArrayOf()) else req.use { it.sendResponseHeaders(200, 21L * 1024 * 1024) }
        }.use { cdn -> ImageTestServer { it.reply(200, qwen(cdn.url).toByteArray()) }.use { api ->
            assertThrows(Exception::class.java) { runBlocking { generate(DASHSCOPE_QWEN_IMAGE, api.url, trusted = true) } }; assertTrue(cache.list().orEmpty().isEmpty())
        } }
    }

    @Test fun cancellationClosesInFlightDownload() = runBlocking {
        val entered = CompletableDeferred<Unit>(); val release = java.util.concurrent.CountDownLatch(1)
        ImageTestServer(true) { req -> entered.complete(Unit); release.await(10, java.util.concurrent.TimeUnit.SECONDS); runCatching { req.reply(200, bytes) } }.use { cdn ->
            ImageTestServer { it.reply(200, qwen(cdn.url).toByteArray()) }.use { api ->
                try { val job = launch { generate(DASHSCOPE_QWEN_IMAGE, api.url, trusted = true) }
                    withTimeout(5000) { entered.await(); job.cancelAndJoin() }; assertTrue(cache.list().orEmpty().isEmpty())
                } finally { release.countDown() }
            }
        }
    }
}
