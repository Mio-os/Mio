package com.mine.mio.generation

import com.mine.mio.core.comfy.*
import android.app.Application
import android.media.MediaFormat
import androidx.lifecycle.SavedStateHandle
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.core.repository.generation.VideoTasks
import com.mine.mio.core.tools.local.videoGenerationTools
import com.mine.mio.feature.creation.VideoCreationModel
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class VideoEntrypointsTest {
    @Test fun seedancePublishesThroughThreeEntrypoints() = verifyEntrypoints(VideoProtocol.SEEDANCE)
    @Test fun aliyunPublishesThroughThreeEntrypoints() = verifyEntrypoints(VideoProtocol.HAPPYHORSE)

    @Test fun comfyPublishesThroughThreeEntrypoints() = verifyEntrypoints(VideoProtocol.COMFYUI)

    private fun verifyEntrypoints(protocol: VideoProtocol) = runBlocking(Dispatchers.IO) {
        val clip = File(requireNotNull(System.getProperty("mio.fixture.mp4"))).readBytes()
        val models = CopyOnWriteArrayList<String>()
        val downloads = CopyOnWriteArrayList<String>()
        ImageTestServer(true) { request ->
            check(request.requestHeaders.getFirst("Authorization") == null)
            downloads += request.requestURI.path
            request.reply(200, clip)
        }.use { cdn ->
            ImageTestServer { exchange ->
                val key = exchange.requestHeaders.getFirst("Authorization").removePrefix("Bearer key-")
                val id = "cgt-$key"
                if (protocol == VideoProtocol.COMFYUI) {
                    val reply = when (exchange.requestURI.path) {
                        "/prompt" -> {
                            val graph = Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject.getValue("prompt").jsonObject
                            check(graph.getValue("2").jsonObject.getValue("inputs").jsonObject["text"] == JsonPrimitive("海浪"))
                            models += key
                            """{"prompt_id":"$id","number":1,"node_errors":{}}"""
                        }
                        "/history/$id" -> """{"$id":{"status":{"status_str":"success","completed":true},"outputs":{"8":{"images":[{"filename":"$key.mp4","type":"output"}]}}}}"""
                        "/view" -> {
                            downloads += exchange.requestURI.query
                            exchange.reply(200,clip)
                            return@ImageTestServer
                        }
                        else -> error("unexpected ComfyUI request")
                    }
                    exchange.reply(200,reply.toByteArray())
                    return@ImageTestServer
                }
                val aliyun = protocol == VideoProtocol.HAPPYHORSE
                val result = if (exchange.requestMethod == "POST") {
                    val body = Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject
                    check(body["model"]?.jsonPrimitive?.content == "ep-$key")
                    models += key
                    if (aliyun) {
                        check(exchange.requestURI.path == "/api/v1/services/aigc/video-generation/video-synthesis")
                        check(exchange.requestHeaders.getFirst("X-DashScope-Async") == "enable")
                        """{"output":{"task_id":"$id","task_status":"PENDING"}}"""
                    } else """{"id":"$id"}"""
                } else {
                    check(exchange.requestURI.path.endsWith("/$id"))
                    if (aliyun) {
                        check(exchange.requestURI.path == "/api/v1/tasks/$id")
                        """{"output":{"task_id":"$id","task_status":"SUCCEEDED","video_url":"${cdn.url}/$key.mp4"}}"""
                    } else """{"id":"$id","status":"succeeded","content":{"video_url":"${cdn.url}/$key.mp4"}}"""
                }
                exchange.reply(200, result.toByteArray())
            }.use { api ->
                val profiles = object : VideoProfileRepository {
                    override val profiles = flowOf(listOf("chat", "flow", "library").map {
                        VideoProfile(it, it, if (protocol == VideoProtocol.SEEDANCE) api.url + "/api/v3" else api.url, "ep-$it", protocol = protocol,
                            workflow = if (protocol == VideoProtocol.COMFYUI) WorkflowImport.read(File(requireNotNull(System.getProperty("mio.fixture.comfy"))).readText())
                                .copy(parameters=listOf(ComfyParameter("prompt","string",listOf(ComfyField("2","text"))))) else null)
                    })
                    override suspend fun access(id: String) = profiles.first().find { it.id == id }?.let { VideoAccess(it, "key-$id") }
                    override suspend fun save(profile: VideoProfile, apiKey: String) = error("unexpected save")
                    override suspend fun delete(id: String) = error("unexpected delete")
                }
                val context = RuntimeEnvironment.getApplication()
                val graph = koinApplication {
                    androidContext(context)
                    modules(repositoryModule, module {
                        single<VideoProfileRepository>(org.koin.core.qualifier.named("local_backend")) { profiles }
                        single<VideoProfileRepository> { profiles }
                        single<OkHttpClient> {
                            val (ssl, trust) = ImageTestServer.tls
                            OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust).build()
                        }
                    })
                }
                Dispatchers.setMain(Dispatchers.Unconfined)
                try {
                    val service = graph.koin.get<VideoGenerationService>()
                    submitTools(service)
                    val library = VideoCreationModel(service, profiles, SavedStateHandle())
                    library.select("library")
                    library.edit("海浪")
                    library.submit()
                    withTimeout(10000) { while (service.tasks.first().size != 3) delay(10) }
                    val queue = graph.koin.get<VideoTasks>()
                    for (task in service.tasks.first()) {
                        val path = context.filesDir.resolve("videos/.staging/${task.id}.part").path
                        val format = MediaFormat.createVideoFormat("video/avc", 32, 32).apply { setLong(MediaFormat.KEY_DURATION, 1000000) }
                        ShadowMediaExtractor.addTrack(DataSource.toDataSource(path), format, clip)
                    }
                    repeat(6) { assertTrue(queue.processDue()) }
                    assertEquals(listOf("chat", "flow", "library"), models.sorted())
                    assertEquals(3, downloads.distinct().size)
                    for (task in service.tasks.first()) {
                        assertEquals(VideoPhase.DONE, task.phase)
                        assertEquals(1000L, task.durationMs)
                        assertArrayEquals(clip, service.file(task)!!.readBytes())
                    }
                    assertFalse(queue.processDue())
                } finally {
                    Dispatchers.resetMain()
                    graph.close()
                }
            }
        }
    }

    private suspend fun submitTools(service: VideoGenerationService) {
        val sessions = port<SessionRepository> { ChatSession("s", "session", "a", config = SessionConfig(videoProfileId = "chat")) }
        val assistant = Assistant("a", "assistant", "")
        val selection = ChatSelection(port<SelectionStore> { StartupSnapshot(assistantId = "a") }, sessions)
        val (submit, query) = videoGenerationTools(selection, port<AssistantRepository> { assistant }, sessions, service,
            mediaJobs = com.mine.mio.core.tools.local.MediaJobProvider())
        val args = buildJsonObject { put("prompt", "海浪") }
        val chat = ToolCallContext(submit, "generate_video", args, "s", replyId = "r", callId = "call_0")
        val flow = chat.copy(flowTaskId = "run/node/main", workspaceConfig = AgentConfigResolver.forDelegation(SessionConfig(videoProfileId = "flow")).copy(presetId = "preset"))
        for (call in listOf(chat, flow, flow)) {
            val result = submit.invoke(args, call)
            assertFalse(result.text, result.isError)
            val id = requireNotNull(videoReceiptId(result.text))
            val read = query.invoke(buildJsonObject { put("task_id", id) }, call)
            assertEquals(id, videoReceiptId(read.text))
        }
    }

    private inline fun <reified T> port(crossinline value: () -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> value() } as T
}
