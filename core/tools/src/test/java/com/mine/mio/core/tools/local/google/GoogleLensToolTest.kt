package com.mine.mio.core.tools.local.google

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.tools.SessionToolPolicy
import com.mine.mio.core.tools.ToolAdmission
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GoogleLensToolTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `google_lens is READ and allowed in PLAN and GUARDED permission modes`() {
        val deps = FakeGoogleDeps()
        val lens = googleTools(deps, bases = listOf(tempDir)).first { it.definition.name == "google_lens" }
        assertEquals(ToolAccess.READ, lens.definition.access)
        assertTrue(SessionToolPolicy.canOffer(SessionPermission.PLAN, lens.definition, canAsk = false))
        assertEquals(ToolAdmission.ALLOW, SessionToolPolicy.decide(SessionPermission.PLAN, lens.definition))
        assertEquals(ToolAdmission.ALLOW, SessionToolPolicy.decide(SessionPermission.GUARDED, lens.definition))
    }

    @Test
    fun `omitting image_source resolves latest session image and uses R2 public URL when connected`() = runBlocking {
        val localImg = File(tempDir, "cat.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val ref = "${LibraryImageReferencePrefix}cat-hash"
        val deps = FakeGoogleDeps()
        val media = FakeMediaRepo(
            connected = true,
            localFiles = mapOf(ref to localImg),
            publicUrls = mapOf(ref to "https://cdn.example.test/cat.jpg"),
        )
        val messages = FakeMessageRepo(
            mapOf(
                "s1" to listOf(
                    ChatMessage(
                        id = "m1",
                        role = ChatRole.User,
                        parts = listOf(ChatMessagePart.Text("帮我搜一下这张图"), ChatMessagePart.Image(ref)),
                    ),
                ),
            ),
        )
        val lens = googleTools(deps, listOf(tempDir), media, messages).first { it.definition.name == "google_lens" }
        val args = buildJsonObject {}
        val res = lens.invoke(args, ToolCallContext(tool = lens, name = lens.definition.name, arguments = args, sessionId = "s1"))

        assertFalse(res.isError, res.text)
        assertTrue(res.text.contains("橘猫"))
        assertEquals(1, deps.fetchedUrls.size)
        assertTrue(deps.fetchedUrls.single().contains("uploadbyurl?url=https%3A%2F%2Fcdn.example.test%2Fcat.jpg"))
        assertEquals(0, deps.uploadedImages.size)
    }

    @Test
    fun `without R2 connected, latest session mio-image falls back to browser upload channel`() = runBlocking {
        val localImg = File(tempDir, "dog.jpg").apply { writeBytes(byteArrayOf(9, 8, 7, 6)) }
        val ref = "${LibraryImageReferencePrefix}dog-hash"
        val deps = FakeGoogleDeps()
        val media = FakeMediaRepo(connected = false, localFiles = mapOf(ref to localImg))
        val messages = FakeMessageRepo(
            mapOf(
                "s2" to listOf(
                    ChatMessage(id = "m1", role = ChatRole.User, parts = listOf(ChatMessagePart.Image(ref))),
                ),
            ),
        )
        val lens = googleTools(deps, listOf(tempDir), media, messages).first { it.definition.name == "google_lens" }
        val args = buildJsonObject { put("image_source", "latest") }
        val res = lens.invoke(args, ToolCallContext(tool = lens, name = lens.definition.name, arguments = args, sessionId = "s2"))

        assertFalse(res.isError, res.text)
        assertTrue(res.text.contains("柯基"))
        assertEquals(0, deps.fetchedUrls.size)
        assertEquals(1, deps.uploadedImages.size)
        assertEquals(4, deps.uploadedImages.single().size)
    }

    private class FakeGoogleDeps : GooglePlatformDeps {
        val fetchedUrls = mutableListOf<String>()
        val uploadedImages = mutableListOf<ByteArray>()

        override fun fetcher(): WebPageFetcher = object : WebPageFetcher {
            override suspend fun fetch(url: String, format: GrabFormat): GrabOutcome {
                fetchedUrls += url
                return GrabOutcome.Ok(
                    text = """{"ai_overview":"这是一只橘猫","visual_matches":[],"product_results":[]}""",
                    finalUrl = url,
                    truncated = false,
                )
            }
        }

        override suspend fun plantConsentCookie() = Unit

        override suspend fun uploadLensImage(imageBytes: ByteArray): GrabOutcome {
            uploadedImages += imageBytes
            return GrabOutcome.Ok(
                text = """{"ai_overview":"这是一只柯基","visual_matches":[],"product_results":[]}""",
                finalUrl = "https://lens.google.com/search?p=ok",
                truncated = false,
            )
        }
    }

    private class FakeMediaRepo(
        connected: Boolean,
        private val localFiles: Map<String, File>,
        private val publicUrls: Map<String, String> = emptyMap(),
    ) : MediaRepository {
        override val settings: StateFlow<MediaSettings> = MutableStateFlow(
            MediaSettings(r2Bucket = if (connected) "bucket" else ""),
        )
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = Unit
        override suspend fun testConnection() = Unit
        override suspend fun setCloudOutput(enabled: Boolean) = Unit
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = false
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
        override suspend fun outboundImageUrl(reference: String): String = publicUrls[reference] ?: error("no url")
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String): StoredMediaImage = error("unused")
        override fun images(): Flow<List<MediaImageEntry>> = emptyFlow()
        override suspend fun imageInfo(reference: String): MediaImageInfo = error("unused")
        override fun imageLink(reference: String): Flow<MediaLink?> = emptyFlow()
        override suspend fun refreshImageLink(reference: String): MediaLink = error("unused")
        override suspend fun previewUrl(reference: String): String = error("unused")
        override suspend fun localCopy(reference: String): File? = localFiles[reference]
        override suspend fun saveLocal(reference: String): File = error("unused")
        override suspend fun restoreOriginal(reference: String, image: ImageBytes): File = error("unused")
        override fun observeImageStorage() = emptyFlow<com.mine.mio.core.domain.repository.GalleryImageStorage>()
        override suspend fun exportBase64(reference: String, destination: OutputStream) = Unit
    }

    private class FakeMessageRepo(
        private val bySession: Map<String, List<ChatMessage>>,
    ) : MessageRepository {
        override suspend fun getTimeline(sessionId: String) = SessionTimeline(bySession[sessionId].orEmpty(), emptyMap())
        override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow = error("unused")
        override suspend fun hasAnyMessage(sessionId: String) = bySession[sessionId].orEmpty().isNotEmpty()
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String): ChatMessage = error("unused")
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) = Unit
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage = error("unused")
        override suspend fun appendAssistant(sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage = error("unused")
        override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage = error("unused")
        override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage = error("unused")
        override suspend fun unfoldSummary(summaryId: String) = Unit
        override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
        override suspend fun selectVersion(messageId: String) = Unit
        override suspend fun delete(messageId: String) = Unit
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = error("unused")
        override suspend fun resetAfter(messageId: String) = Unit
    }
}
