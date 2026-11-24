package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.generation.AdvancedImageProfile
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class GeneratedImageDeletionAuditTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `deleted generated reference cannot reuse another live works shared file`() = runBlocking {
        val original = temporary.root.resolve("shared.png").apply {
            writeBytes(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="))
        }
        val sessions = ImageGenToolTest.FakeSessionRepo(ChatSession("s", "s", "a"))
        val assistants = ImageGenToolTest.FakeAssistantRepo(Assistant("a", "name", "", "chat"))
        val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        val profile = AdvancedImageProfile("advanced", "image", "https://image.test", "model")
        val profiles = object : AdvancedImageProfileRepository {
            override val profiles = flowOf(listOf(profile))
            override suspend fun access(id: String) = AdvancedImageAccess(profile, "test-key")
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val transport = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
                aspectRatio: String, deliver: suspend (ImageBytes) -> T): T = deliver(ImageBytes { it.write(original.readBytes()) })
        }
        var sequence = 0
        val live = mutableSetOf<String>()
        // Production publishing creates separate work identities for identical bytes;
        // ownership deletion retains the content-addressed file while another work owns it.
        val media = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MediaRepository::class.java)) { _, method, args ->
            when (method.name) {
                "publishCreation" -> {
                    val reference = "mio-image://v1/deletion-audit-${temporary.root.name}-${++sequence}"
                    live += reference
                    StoredMediaImage(reference, original)
                }
                "localCopy" -> original.takeIf { (args[0] as String) in live }
                "deleteImages" -> {
                    @Suppress("UNCHECKED_CAST")
                    val refs = args[0] as Set<String>
                    refs.count { live.remove(it) }.also { if (live.isEmpty()) original.delete() }
                }
                else -> error("Unexpected media operation: ${method.name}")
            }
        } as MediaRepository
        val generator = AdvancedImageGenTool(selection, assistants, sessions,
            AdvancedImageGenerationService(profiles, transport), media)
        val generationArgs = buildJsonObject { put("prompt", "same image") }
        suspend fun generate(): String {
            val result = generator.invoke(generationArgs, ToolCallContext(generator, generator.definition.name,
                generationArgs, "s", context = RunContext(overrideConfig = SessionConfig(advancedImageProfileId = "advanced"))))
            assertFalse(result.text, result.isError)
            return result.images.single()
        }
        val removed = generate()
        val retained = generate()
        assertNotEquals(removed, retained)
        media.deleteImages(setOf(removed))
        assertNull(media.localCopy(removed))
        assertTrue(original.isFile)

        val reader = ReadImageTool(listOf(temporary.root), temporary.root.resolve("read-cache"), media)
        val args = buildJsonObject { put("path", removed) }
        val result = reader.invoke(args, ToolCallContext(reader, reader.definition.name, args, "s"))
        assertTrue("The media repository rejected this deleted work identity, but read_image revived it from its process map", result.isError)
        val retainedArgs = buildJsonObject { put("path", retained) }
        val available = reader.invoke(retainedArgs, ToolCallContext(reader, reader.definition.name, retainedArgs, "s"))
        assertFalse("Deleting one work must preserve the other work's shared file: ${available.text}", available.isError)
    }
}
