package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.generation.AdvancedImageProfile
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class GeneratedImageReadAuditTest {
    @get:Rule val temporary = TemporaryFolder()
    private val directory: File get() = temporary.root

    @Test
    fun `advanced image artifact can be opened by the Agent image reader`() = runBlocking {
        val reference = "mio-image://v1/test-work"
        val original = directory.resolve("work.png").apply {
            writeBytes(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="))
        }
        val sessions = ImageGenToolTest.FakeSessionRepo(ChatSession("s", "s", "a"))
        val assistants = ImageGenToolTest.FakeAssistantRepo(Assistant("a", "name", "", modelId = "chat"))
        val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        val profile = AdvancedImageProfile("advanced", "image", "https://image.test", "model")
        val profiles = object : AdvancedImageProfileRepository {
            override val profiles = flowOf(listOf(profile))
            override suspend fun access(id: String) = AdvancedImageAccess(profile, "test-key").takeIf { id == profile.id }
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val transport = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
                aspectRatio: String, deliver: suspend (ImageBytes) -> T): T = deliver(ImageBytes { it.write(original.readBytes()) })
        }
        val media = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MediaRepository::class.java)) { _, method, args ->
            when (method.name) {
                "publishCreation" -> StoredMediaImage(reference, original)
                "localCopy" -> original.takeIf { args[0] == reference }
                else -> error("Unexpected media operation: ${method.name}")
            }
        } as MediaRepository
        val generator = AdvancedImageGenTool(selection, assistants, sessions,
            AdvancedImageGenerationService(profiles, transport), media)
        val generationArgs = buildJsonObject { put("prompt", "a cat") }
        val generated = generator.invoke(generationArgs, ToolCallContext(generator, generator.definition.name,
            generationArgs, "s", context = RunContext(overrideConfig = SessionConfig(advancedImageProfileId = "advanced"))))
        assertFalse(generated.isError, generated.text)
        assertEquals(reference, generated.images.single())
        assertTrue(original.isFile)

        val reader = ReadImageTool(listOf(directory), directory.resolve("read-cache"), media)
        val readArgs = buildJsonObject { put("path", generated.images.single()) }
        val read = reader.invoke(readArgs, ToolCallContext(reader, reader.definition.name, readArgs, "s"))
        assertFalse(read.isError, "A generated, locally present artifact should resolve for inspection: ${read.text}")
    }
}
