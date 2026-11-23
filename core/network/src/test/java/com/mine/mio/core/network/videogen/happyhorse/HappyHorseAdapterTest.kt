package com.mine.mio.core.network.videogen.happyhorse

import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.model.generation.*
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.network.videogen.VideoNetworkGateway
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HappyHorseAdapterTest {
    private val gateway = VideoNetworkGateway(OkHttpClient())
    private fun profile(url: String) = VideoProfile("id", "阿里云", url, "happyhorse-1.1-t2v",
        protocol = VideoProtocol.HAPPYHORSE)

    @Test fun bailianSubmitAndQueryExamples() = runBlocking {
        val states = ArrayDeque(listOf("PENDING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELED", "UNKNOWN"))
        ImageTestServer { request ->
            check(request.requestHeaders.getFirst("Authorization") == "Bearer sample")
            val result = if (request.requestMethod == "POST") {
                check(request.requestURI.path == "/api/v1/services/aigc/video-generation/video-synthesis")
                check(request.requestHeaders.getFirst("X-DashScope-Async") == "enable")
                val expected = """{"model":"happyhorse-1.1-t2v","input":{"prompt":"纸板火车"},"parameters":{"resolution":"720P","ratio":"16:9","duration":5}}"""
                check(Json.parseToJsonElement(request.requestBody.reader().readText()) == Json.parseToJsonElement(expected))
                """{"output":{"task_status":"PENDING","task_id":"task-1"},"request_id":"request-1"}"""
            } else {
                check(request.requestMethod == "GET" && request.requestURI.path == "/api/v1/tasks/task-1")
                check(request.requestHeaders.getFirst("X-DashScope-Async") == null)
                val status = states.removeFirst()
                val field = when (status) {
                    "SUCCEEDED" -> ""","video_url":"https://cdn.example/video.mp4?Expires=fixture" """
                    "FAILED" -> ""","code":"InvalidParameter","message":"The parameter is invalid." """
                    else -> ""
                }
                """{"output":{"task_id":"task-1","task_status":"$status"$field},"request_id":"request-2"}"""
            }
            request.reply(200, result.toByteArray())
        }.use { server ->
            val profile = profile(server.url + "/").copy(resolution = "720P", duration = 5)
            val id = gateway.create(profile, "sample", "纸板火车")
            assertEquals("task-1", id)
            val results = List(6) { gateway.query(profile, "sample", id) }
            assertEquals(listOf(VideoPhase.QUEUED, VideoPhase.RUNNING, VideoPhase.DOWNLOADING, VideoPhase.FAILED,
                VideoPhase.CANCELLED, VideoPhase.EXPIRED), results.map { it.phase })
            assertEquals("InvalidParameter：The parameter is invalid.", results[3].errorCode)
            assertEquals("https://cdn.example/video.mp4?Expires=fixture", results[2].download)
        }
    }

    @Test fun surfacesProviderCodeAndMessageOnHttpFailure() = runBlocking {
        val bodies = ArrayDeque(listOf(
            """{"code":"DataInspectionFailed","message":"Input data may contain inappropriate content."}""",
            """{"error":{"code":"InvalidParameter","message":"Unsupported resolution"}}""",
        ))
        ImageTestServer { it.reply(400, bodies.removeFirst().toByteArray()) }.use { server ->
            val p = profile(server.url)
            val aliyun = assertThrows(VideoHttpFailure::class.java) { runBlocking { gateway.create(p, "k", "测试") } }
            assertEquals(400, aliyun.status)
            assertEquals("DataInspectionFailed：Input data may contain inappropriate content.", aliyun.detail)
            val nested = assertThrows(VideoHttpFailure::class.java) { runBlocking { gateway.create(p, "k", "测试") } }
            assertEquals(400, nested.status)
            assertEquals("InvalidParameter：Unsupported resolution", nested.detail)
        }
    }

    @Test fun customBaseDefaultsAndProtocolLimits() = runBlocking {
        ImageTestServer { request ->
            check(request.requestURI.path == "/gateway/api/v1/services/aigc/video-generation/video-synthesis")
            val body = Json.parseToJsonElement(request.requestBody.reader().readText()).jsonObject
            check(body["model"] == JsonPrimitive("my-model"))
            check(body["parameters"] == buildJsonObject { put("ratio", "21:9") })
            request.reply(200, """{"output":{"task_id":"abc"}}""".toByteArray())
        }.use { api ->
            for (suffix in listOf("/gateway", "/gateway/api/v1/")) {
                val p = profile(api.url + suffix).copy(wireId = "my-model", aspectRatio = "21:9")
                assertEquals("abc", gateway.create(p, "key", "片段"))
                for (seconds in listOf(3, 15)) p.copy(duration = seconds, resolution = "1080P")
                for (seconds in listOf(2, 16)) assertThrows(IllegalArgumentException::class.java) { p.copy(duration = seconds) }
                assertThrows(IllegalArgumentException::class.java) { p.copy(resolution = "720p") }
            }
        }
    }

    @Test fun mismatchedIdAndMalformedResultsFail() = runBlocking {
        val bodies = ArrayDeque(listOf("""{"output":{"task_id":"another","task_status":"RUNNING"}}""",
            """{"output":{"task_id":"abc","task_status":"SUCCEEDED"}}""", """{"output":{"task_id":"abc","task_status":"OTHER"}}"""))
        ImageTestServer { it.reply(200, bodies.removeFirst().toByteArray()) }.use { server ->
            repeat(3) { assertTrue(runCatching { gateway.query(profile(server.url), "k", "abc") }.isFailure) }
        }
    }
}
