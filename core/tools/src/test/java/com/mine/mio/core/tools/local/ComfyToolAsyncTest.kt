package com.mine.mio.core.tools.local

import com.mine.mio.core.comfy.*
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.*
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class ComfyToolAsyncTest {
    @TestFactory fun `工作流自有notify参数保留原类型且不改变宿主默认通知`() = listOf(false, true).map { video ->
        DynamicTest.dynamicTest("video=$video") {
            runBlocking {
                Fixture(workflowNotify = true).use { fixture ->
                    val tool = fixture.tool(video)
                    val definition = tool.definitionFor(fixture.config)
                    val schema = definition.inputSchema
                    assertEquals("string", schema.getValue("properties").jsonObject.getValue("notify").jsonObject.getValue("type").jsonPrimitive.content)
                    assertTrue(JsonPrimitive("notify") in schema.getValue("required").jsonArray)
                    val args = buildJsonObject { put("prompt", "cat"); put("notify", "false") }
                    val offer = (tool as com.mine.mio.core.domain.tool.ComfyOfferTool).resolveComfyOffer(fixture.config)
                    val call = ToolCallContext(tool, definition.name, args, "s", callId = "call", comfyOffer = offer)
                    val result = withTimeout(5000) { tool.invoke(args, call) }
                    assertFalse(result.isError, result.text)
                    assertEquals(args, fixture.submitted)
                    assertEquals("automatic", Json.parseToJsonElement(result.text).jsonObject.getValue("notification").jsonPrimitive.content)
                    fixture.finish(video)
                    assertTrue(withTimeout(5000) { fixture.event.await() }.notify)
                }
            }
        }
    }

    @TestFactory fun `Comfy工具始终后台并剥离通知选项后编译工作流`() = listOf(false, true).flatMap { video ->
        listOf(null to false, false to false, null to true, true to true).map { (notify, silent) ->
            DynamicTest.dynamicTest("video=$video notify=$notify silent=$silent") {
                runBlocking {
                    Fixture().use { fixture ->
                        val tool = fixture.tool(video)
                        val definition = tool.definitionFor(fixture.config)
                        val properties = definition.inputSchema.getValue("properties").jsonObject
                        assertEquals(setOf("prompt", "notify"), properties.keys)
                        assertEquals("boolean", properties.getValue("notify").jsonObject.getValue("type").jsonPrimitive.content)
                        val args = buildJsonObject { put("prompt", "cat"); notify?.let { put("notify", it) } }
                        val offer = (tool as com.mine.mio.core.domain.tool.ComfyOfferTool).resolveComfyOffer(fixture.config)
                        val call = ToolCallContext(tool, definition.name, args, "s", callId = "call",
                            comfyOffer = offer, context = RunContext(silentBackgroundJobs = silent))
                        val result = withTimeout(5000) { tool.invoke(args, call) }
                        assertFalse(result.isError, result.text)
                        assertTrue(result.images.isEmpty())
                        assertTrue(result.artifacts.isEmpty())
                        assertEquals(buildJsonObject { put("prompt", "cat") }, fixture.submitted)
                        assertFalse(fixture.event.isCompleted)
                        val receipt = Json.parseToJsonElement(result.text).jsonObject
                        val expectedNotify = notify ?: !silent
                        assertEquals(if (expectedNotify) "automatic" else "silent", receipt.getValue("notification").jsonPrimitive.content)
                        val instruction = receipt.getValue("instruction").jsonPrimitive.content
                        if (expectedNotify) {
                            for (phrase in listOf("自动通知", "结束当前轮", "不要反复查询"))
                                assertTrue(phrase in instruction, instruction)
                        } else assertTrue("不自动通知" in instruction, instruction)
                        val id = receipt.getValue("task_id").jsonPrimitive.content
                        assertEquals("running", fixture.jobs.jobs.value.single().state)
                        fixture.finish(video)
                        val event = withTimeout(5000) { fixture.event.await() }
                        assertEquals(id, event.jobId)
                        assertEquals(expectedNotify, event.notify)
                        assertEquals(definition.name, event.sourceTool)
                        assertEquals(AgentEvent.Kind.FINISHED, event.kind)
                        assertEquals(if (video) "video" else "image", event.artifacts.single().kind)
                        val query = fixture.query(video)
                        val lookup = buildJsonObject { put("task_id", id) }
                        val queried = query.invoke(lookup, call.copy(tool = query, name = query.definition.name, arguments = lookup))
                        assertFalse(queried.isError, queried.text)
                        val status = Json.parseToJsonElement(queried.text).jsonObject
                        assertFalse("notification" in status)
                        assertTrue("不要反复调用" in status.getValue("instruction").jsonPrimitive.content)
                        assertTrue("work" in status)
                    }
                }
            }
        }
    }

    private class Fixture(workflowNotify: Boolean = false) : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val config = SessionConfig(advancedImageProfileId = "image", videoProfileId = "video")
        val event = CompletableDeferred<AgentEvent>()
        var submitted: JsonObject? = null
        private val imageState = MutableStateFlow<List<ImageJob>>(emptyList())
        private val videoState = MutableStateFlow<List<VideoTask>>(emptyList())
        private val graph = WorkflowImport.read("""{"1":{"class_type":"Caption","inputs":{"text":""}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
            .copy(parameters = buildList {
                add(ComfyParameter("prompt", "string", listOf(ComfyField("1", "text"))))
                if (workflowNotify) add(ComfyParameter("notify", "string", listOf(ComfyField("1", "text"))))
            })
        private val imageService = object : ComfyImageJobs {
            override val jobs = imageState
            override suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String,
                operation: String, offer: ComfyOffer?): ImageJob {
                requireNotNull(offer).graph.compile(args)
                submitted = args
                return ImageJob(UUID.randomUUID().toString(), owner, "待提交").also { imageState.value = listOf(it) }
            }
            override suspend fun get(id: String, owner: String) = imageState.value.find { it.id == id && it.owner == owner }
            override suspend fun resume(id: String, owner: String) = Unit
            override suspend fun run() = Unit
        }
        private val videoService = object : VideoGenerationService {
            override val tasks = videoState
            override fun observe(id: String) = videoState.map { tasks -> tasks.find { it.id == id } }
            override suspend fun offer(id: String) = ComfyOffer(id, "https://comfy.test", graph)
            override suspend fun workflow(profileId: String) = graph
            override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String) = error("requires workflow")
            override suspend fun submitBound(profileId: String, prompt: String, owner: String, operation: String,
                arguments: JsonObject, offer: ComfyOffer?): VideoTask {
                requireNotNull(offer).graph.compile(arguments)
                submitted = arguments
                return VideoTask(UUID.randomUUID().toString(), owner, prompt, profileId, VideoPhase.PENDING, "", 0, 0)
                    .also { videoState.value = listOf(it) }
            }
            override suspend fun find(id: String, owner: String) = videoState.value.find { it.id == id && it.owner == owner }
            override suspend fun stopTracking(id: String) = Unit
            override suspend fun resume(id: String) = Unit
            override suspend fun removeWork(id: String) = Unit
            override fun file(task: VideoTask) = null
        }
        val jobs = MediaJobProvider(videos = videoService, comfyImages = imageService,
            sink = BackgroundResultSink { event.complete(it) }, scope = scope)
        private val assistants = ImageGenToolTest.FakeAssistantRepo(Assistant("a", "assistant", ""))
        private val sessions = ImageGenToolTest.FakeSessionRepo(ChatSession("s", "session", "a", config = config))
        private val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        private val media = Proxy.newProxyInstance(MediaRepository::class.java.classLoader,
            arrayOf(MediaRepository::class.java)) { _, _, _ -> error("queue owns image publishing") } as MediaRepository
        private val advanced: AdvancedImageGenTool
        private val videos = videoGenerationTools(selection, assistants, sessions, videoService, mediaJobs = jobs)

        init {
            val profile = AdvancedImageProfile("image", "ComfyUI", "https://comfy.test", "workflow",
                protocol = AdvancedImageProtocol.COMFYUI, workflow = graph)
            val profiles = object : AdvancedImageProfileRepository {
                override val profiles = flowOf(listOf(profile))
                override suspend fun access(id: String) = AdvancedImageAccess(profile, "").takeIf { id == profile.id }
                override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            }
            val transport = object : AdvancedImageGenerationRepository {
                override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                    deliver: suspend (ImageBytes) -> T): T = error("ComfyUI must use durable queue")
            }
            advanced = AdvancedImageGenTool(selection, assistants, sessions, AdvancedImageGenerationService(profiles, transport),
                media, jobs = imageService, mediaJobs = jobs)
        }

        fun tool(video: Boolean): Tool = if (video) videos.first() else advanced
        fun query(video: Boolean): Tool = if (video) videos.last() else ComfyImageQuery(imageService)
        fun finish(video: Boolean) {
            if (video) videoState.value = videoState.value.map { it.copy(phase = VideoPhase.DONE) }
            else imageState.value = imageState.value.map { it.copy(state = "已保存", image = "mio-image://v1/work") }
        }
        override fun close() { scope.cancel() }
    }
}
