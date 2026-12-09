package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy

class DualImageDispatchTest {
    @TempDir lateinit var directory: File
    private val bytes = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private fun profiles(profile: AdvancedImageProfile) = object : AdvancedImageProfileRepository {
        override val profiles = flowOf(listOf(profile))
        override suspend fun access(id: String) = AdvancedImageAccess(profile, "private-key").takeIf { id == profile.id }
        override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private fun pair(count: IntArray, protocol: AdvancedImageProtocol = AdvancedImageProtocol.GEMINI,
        events: MutableList<AgentEvent> = mutableListOf()): List<Tool> {
        val assistant = Assistant("a", "name", "")
        val sessions = ImageGenToolTest.FakeSessionRepo(ChatSession(id = "s", title = "s", assistantId = "a"))
        val assistants = ImageGenToolTest.FakeAssistantRepo(assistant)
        val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        val simpleTransport = object : ImageGenerationRepository {
            override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray { count[0]++; return bytes }
        }
        val advancedTransport = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
                aspectRatio: String, deliver: suspend (ImageBytes) -> T): T {
                assertEquals(protocol, access.profile.protocol); count[1]++; return deliver(ImageBytes { it.write(bytes) })
            }
        }
        val media = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MediaRepository::class.java)) { _, method, _ ->
            check(method.name == "publishCreation"); StoredMediaImage("library://work", directory.resolve("work.png"))
        } as MediaRepository
        val jobs = MediaJobProvider(sink = BackgroundResultSink { events += it }, scope = CoroutineScope(Dispatchers.Unconfined))
        val simple = ImageGenTool(selection, assistants, sessions, ImageGenToolTest.FakeModelRepo(ModelInfo("simple", "one", "same name", "p", type = ModelType.IMAGE)),
            ImageGenToolTest.FakeProviderRepo(Provider("p", "provider", ProviderType.OpenAI)), simpleTransport, directory, media, mediaJobs = jobs)
        val privateConfig = profiles(AdvancedImageProfile("advanced", "same name", "https://image.test/v1beta", "one", protocol = protocol))
        val advanced = AdvancedImageGenTool(selection, assistants, sessions, AdvancedImageGenerationService(privateConfig, advancedTransport), media,
            mediaJobs = jobs)
        return listOf(simple, advanced)
    }
    @TestFactory fun flowNodeCallsBothToolsWithItsOwnBinding() = AdvancedImageProtocol.entries.filter { it != AdvancedImageProtocol.COMFYUI }.map { protocol -> DynamicTest.dynamicTest(protocol.name) {
        val counts = IntArray(2); val events = mutableListOf<AgentEvent>(); val tools = pair(counts, protocol, events)
        val config = com.mine.mio.core.domain.session.AgentConfigResolver.forDelegation(
            SessionConfig(imageModelId = "simple", advancedImageProfileId = "advanced", presetId = "preset"))
        val args = buildJsonObject { put("prompt", "cat") }
        for (tool in tools) {
            val result = runBlocking { tool.invoke(args, ToolCallContext(tool, tool.definition.name, args, "s", context = RunContext(overrideConfig = config))) }
            assertFalse(result.isError, result.text)
            if (tool.definition.name == "generate_image") assertEquals(listOf("library://work"), result.images)
            else {
                assertTrue(result.images.isEmpty())
                assertEquals(AgentEvent.Kind.FINISHED, events.single().kind)
                assertEquals("library://work", events.single().artifacts.single().uri)
            }
        }
        assertArrayEquals(intArrayOf(1, 1), counts)
    } }

    @TestFactory fun rejectsWithoutAnyTransmission() = listOf(
        0 to """{"prompt":{}}""", 0 to """{"prompt":[]}""", 0 to """{"prompt":true}""",
        1 to """{"prompt":42}""", 1 to """{"prompt":"yes","aspect_ratio":"bad"}""",
        1 to """{"prompt":"yes","aspect_ratio":null}""", 1 to """{"prompt":"yes","steps":3}""",
        0 to """{"prompt":"wrong binding"}""", 1 to """{"prompt":"wrong binding"}""",
    ).map { (index, json) -> DynamicTest.dynamicTest("$index: $json") {
        val counts = IntArray(2)
        val events = mutableListOf<AgentEvent>()
        val selected = pair(counts, events = events)[index]
        val wrong = "wrong binding" in json
        val config = SessionConfig(imageModelId = if (wrong) "advanced" else "simple",
            advancedImageProfileId = if (wrong) "simple" else "advanced")
        val args = Json.parseToJsonElement(json).jsonObject
        val result = runBlocking { selected.invoke(args, ToolCallContext(selected, selected.definition.name, args, "s",
            context = RunContext(overrideConfig = config))) }
        if (index == 1 && wrong) {
            assertFalse(result.isError)
            assertEquals(AgentEvent.Kind.FAILED, events.single().kind)
        } else assertTrue(result.isError)
        assertArrayEquals(intArrayOf(0, 0), counts)
    } }
    @TestFactory fun residentGroups() = (0..3).map { mask -> DynamicTest.dynamicTest("groups $mask") {
        val tools = pair(IntArray(2)); val selected = tools.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
        assertEquals(selected, residentTools(tools, selected.map { it.definition.group }))
        assertEquals(listOf("generate_image", "generate_image_advanced"), tools.map { it.definition.name })
        assertEquals(listOf("image", "image_advanced"), tools.map { it.definition.group })
    } }
    @TestFactory fun dispatch() = listOf(false, true).flatMap { advanced -> listOf(false, true).flatMap { bound ->
        listOf(false, true).flatMap { otherBound -> listOf(false, true).map { valid ->
            DynamicTest.dynamicTest("advanced=$advanced bound=$bound other=$otherBound valid=$valid") {
                val count = IntArray(2); val index = if (advanced) 1 else 0
                val events = mutableListOf<AgentEvent>(); val selected = pair(count, events = events)[index]
                val cfg = SessionConfig(imageModelId = if (if (advanced) otherBound else bound) "simple" else "",
                    advancedImageProfileId = if (if (advanced) bound else otherBound) "advanced" else "")
                val args = buildJsonObject { put("prompt", if (valid) "cat" else " ") }
                val result = runBlocking { selected.invoke(args, ToolCallContext(selected, selected.definition.name, args, "s",
                    context = RunContext(overrideConfig = cfg))) }
                if (advanced && valid) {
                    assertFalse(result.isError, result.text)
                    assertEquals(if (bound) AgentEvent.Kind.FINISHED else AgentEvent.Kind.FAILED, events.single().kind)
                } else assertEquals(!(valid && bound), result.isError, result.text)
                assertEquals(if (valid && bound) 1 else 0, count[index]); assertEquals(0, count[1 - index])
            }
        } }
    } }
}
