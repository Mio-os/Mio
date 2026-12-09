package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.AdvancedImageProfile
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir

class ImageToolAsyncTest {
    @TempDir lateinit var directory: File

    @Test fun `普通图片默认等待产物且不创建后台任务`() = runBlocking {
        Fixture(directory).use { fixture ->
            val tool = fixture.simple()
            val args = buildJsonObject { put("prompt", "cat") }
            val pending = async(Dispatchers.Default) { tool.invoke(args, fixture.call(tool, args)) }
            withTimeout(5000) { fixture.started.await() }
            assertFalse(pending.isCompleted)
            assertTrue(fixture.jobs.jobs.value.isEmpty())
            fixture.release.complete(Unit)
            val result = pending.await()
            assertFalse(result.isError, result.text)
            assertEquals(listOf("mio-image://v1/work"), result.images)
            assertFalse(fixture.event.isCompleted)
        }
    }

    @TestFactory fun `后台图片先返回再完成且遵守通知选项`() = listOf(false, true).flatMap { advanced ->
        listOf(null to false, false to false, null to true, true to true).map { (notify, silent) ->
            DynamicTest.dynamicTest("advanced=$advanced notify=$notify silent=$silent") {
                runBlocking {
                    Fixture(directory).use { fixture ->
                        val tool = if (advanced) fixture.advanced() else fixture.simple()
                        val args = buildJsonObject {
                            put("prompt", "cat")
                            if (!advanced) put("background", true)
                            notify?.let { put("notify", it) }
                        }
                        val context = RunContext(silentBackgroundJobs = silent)
                        val result = withTimeout(5000) { tool.invoke(args, fixture.call(tool, args, context)) }
                        assertFalse(result.isError, result.text)
                        withTimeout(5000) { fixture.started.await() }
                        val expectedNotify = notify ?: !silent
                        if (expectedNotify) {
                            for (instruction in listOf("自动通知", "结束当前轮", "不要反复查询"))
                                assertTrue(instruction in result.text, result.text)
                        } else assertTrue("不自动通知" in result.text, result.text)
                        assertTrue(result.images.isEmpty())
                        assertTrue("job_id=" in result.text)
                        assertEquals("running", fixture.jobs.jobs.value.single().state)
                        assertFalse(fixture.event.isCompleted)
                        fixture.release.complete(Unit)
                        val event = withTimeout(5000) { fixture.event.await() }
                        assertEquals(expectedNotify, event.notify)
                        assertEquals(tool.definition.name, event.sourceTool)
                        assertEquals("s", event.sessionId)
                        assertEquals(AgentEvent.Kind.FINISHED, event.kind)
                        assertEquals("mio-image://v1/work", event.artifacts.single().uri)
                        assertEquals("finished", fixture.jobs.jobs.value.single().state)
                    }
                }
            }
        }
    }

    @Test fun `高级图片不再接受切换前后台参数`() = runBlocking {
        Fixture(directory).use { fixture ->
            val tool = fixture.advanced()
            assertFalse("background" in tool.definition.inputSchema.getValue("properties").jsonObject)
            val args = buildJsonObject { put("prompt", "cat"); put("background", false) }
            val result = tool.invoke(args, fixture.call(tool, args))
            assertTrue(result.isError)
            assertFalse(fixture.started.isCompleted)
            assertTrue(fixture.jobs.jobs.value.isEmpty())
        }
    }

    private class Fixture(private val directory: File) : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val event = CompletableDeferred<AgentEvent>()
        val jobs = MediaJobProvider(sink = BackgroundResultSink { event.complete(it) }, scope = scope)
        private val bytes = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        private val assistants = ImageGenToolTest.FakeAssistantRepo(Assistant("a", "assistant", ""))
        private val sessions = ImageGenToolTest.FakeSessionRepo(ChatSession("s", "session", "a",
            config = SessionConfig(imageModelId = "image", advancedImageProfileId = "advanced")))
        private val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        private val media = Proxy.newProxyInstance(MediaRepository::class.java.classLoader,
            arrayOf(MediaRepository::class.java)) { _, method, _ ->
            check(method.name == "publishCreation")
            StoredMediaImage("mio-image://v1/work", directory.resolve("work.png"))
        } as MediaRepository

        fun simple() = ImageGenTool(selection, assistants, sessions,
            ImageGenToolTest.FakeModelRepo(ModelInfo("image", "wire", "image", "p", type = ModelType.IMAGE)),
            ImageGenToolTest.FakeProviderRepo(Provider("p", "provider", ProviderType.OpenAI)),
            object : ImageGenerationRepository {
                override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray {
                    started.complete(Unit); release.await(); return bytes
                }
            }, directory, media, mediaJobs = jobs)

        fun advanced(): AdvancedImageGenTool {
            val profile = AdvancedImageProfile("advanced", "advanced", "https://image.test", "wire")
            val profiles = object : AdvancedImageProfileRepository {
                override val profiles = flowOf(listOf(profile))
                override suspend fun access(id: String) = AdvancedImageAccess(profile, "key").takeIf { id == profile.id }
                override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            }
            val transport = object : AdvancedImageGenerationRepository {
                override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                    deliver: suspend (ImageBytes) -> T): T {
                    started.complete(Unit); release.await(); return deliver(ImageBytes { it.write(bytes) })
                }
            }
            return AdvancedImageGenTool(selection, assistants, sessions, AdvancedImageGenerationService(profiles, transport),
                media, mediaJobs = jobs)
        }

        fun call(tool: Tool, args: JsonObject, context: RunContext = RunContext()) =
            ToolCallContext(tool, tool.definition.name, args, "s", context = context)

        override fun close() { scope.cancel() }
    }
}
