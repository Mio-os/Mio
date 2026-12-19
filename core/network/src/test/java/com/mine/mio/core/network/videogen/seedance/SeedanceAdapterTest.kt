package com.mine.mio.core.network.videogen.seedance

import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.network.comfy.ComfyClient
import com.mine.mio.core.network.http.OutboundUrlGuard
import com.mine.mio.core.network.videogen.VideoNetworkGateway
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class SeedanceAdapterTest {
    @TempDir lateinit var dir: File

    @Test fun officialCreatePollAndDownload() = runBlocking {
        val clip = javaClass.getResourceAsStream("/seedance/sample.mp4")!!.use { it.readBytes() }
        val requests = CopyOnWriteArrayList<List<String?>>()
        val downloads = CopyOnWriteArrayList<Pair<String, String?>>()
        val states = ArrayDeque(listOf("queued", "running", "succeeded", "failed", "cancelled", "expired"))
        ImageTestServer(true) { exchange ->
            downloads += exchange.requestURI.toString() to exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, clip)
        }.use { cdn ->
            ImageTestServer { exchange ->
                requests += listOf(exchange.requestMethod, exchange.requestURI.path, exchange.requestHeaders.getFirst("Authorization"),
                    exchange.requestBody.reader().readText(), exchange.requestHeaders.getFirst("Content-Type"))
                val result = if (exchange.requestMethod == "POST") """{"id":"cgt-contract"}""" else {
                    val status = states.removeFirst()
                    """{"id":"cgt-contract","model":"doubao-seedance-2-0-260128","status":"$status","content":{"video_url":"${cdn.url}/clip?signature=fixture"},"error":{"code":"InvalidParameter"},"usage":{"total_tokens":25},"duration":5}"""
                }
                exchange.reply(200, result.toByteArray())
            }.use { api ->
                val (ssl, trust) = ImageTestServer.tls
                val okHttp = OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust).build()
                // 测试使用本机 127.0.0.1 模拟外部 HTTPS CDN；默认生产构造严格使用 OutboundUrlGuard::checkUrl（见 OutboundUrlGuardTest）
                val gateway = VideoNetworkGateway(
                    base = okHttp,
                    comfy = ComfyClient(okHttp),
                    urlValidator = { url, origin -> if (url.host == "127.0.0.1") null else OutboundUrlGuard.checkUrl(url, origin) },
                )
                val profile = VideoProfile("id", "测试", api.url + "/api/v3/", "doubao-seedance-2-0-260128")
                val id = gateway.create(profile, "test-only", "慢慢推近窗台")
                assertEquals("cgt-contract", id)
                val replies = List(6) { gateway.query(profile, "test-only", id) }
                assertEquals(listOf(VideoPhase.QUEUED, VideoPhase.RUNNING, VideoPhase.DOWNLOADING, VideoPhase.FAILED,
                    VideoPhase.CANCELLED, VideoPhase.EXPIRED), replies.map { it.phase })
                val file = dir.resolve("clip.mp4")
                gateway.download(replies[2].download!!, file)
                assertArrayEquals(clip, file.readBytes())
                assertEquals(listOf("/clip?signature=fixture" to null), downloads.toList())
                val path = "/api/v3/contents/generations/tasks"
                assertEquals(listOf("POST", path, "Bearer test-only"), requests.first().take(3))
                assertTrue(requests.first()[4]!!.startsWith("application/json"))
                val expected = """{"model":"doubao-seedance-2-0-260128","content":[{"type":"text","text":"慢慢推近窗台"}],"ratio":"16:9"}"""
                assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(requests.first()[3]!!))
                assertTrue(requests.drop(1).all { it.take(3) == listOf("GET", "$path/$id", "Bearer test-only") })
                assertEquals(7, requests.size)
            }
        }
    }

    @Test fun optionalParametersKeepOfficialJsonTypes() = runBlocking {
        val payloads = CopyOnWriteArrayList<JsonObject>()
        ImageTestServer { exchange ->
            payloads += Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject
            exchange.reply(200, """{"id":"cgt-test"}""".toByteArray())
        }.use { api ->
            val gateway = VideoNetworkGateway(OkHttpClient())
            for (ratio in VideoProtocol.SEEDANCE.ratios) for (seconds in VideoProtocol.SEEDANCE.durations) for (size in VideoProtocol.SEEDANCE.resolutions) {
                gateway.create(VideoProfile("p", "p", api.url, "ep-private", ratio, duration = seconds, resolution = size), "k", "片段")
                val body = payloads.last()
                assertEquals(JsonPrimitive(seconds), body["duration"])
                assertEquals(JsonPrimitive(size), body["resolution"])
                assertEquals(JsonPrimitive(ratio), body["ratio"])
            }
        }
    }

    @Test fun ambiguousOrRejectedCreateIsNeverRetried() = runBlocking {
        for (code in listOf(401, 403, 429, 503, 307, 200)) {
            var hits = 0
            ImageTestServer { exchange ->
                hits++
                exchange.responseHeaders.add("Retry-After", "0")
                exchange.responseHeaders.add("Location", "/another")
                exchange.reply(code, "{}".toByteArray())
            }.use { api ->
                val gateway = VideoNetworkGateway(OkHttpClient())
                assertTrue(runCatching { gateway.create(VideoProfile("id","x",api.url,"ep-test"), "k", "x") }.isFailure)
                assertEquals(1, hits)
                assertTrue(runCatching { gateway.download(api.url, dir.resolve("bad")) }.isFailure)
            }
        }
    }
}
