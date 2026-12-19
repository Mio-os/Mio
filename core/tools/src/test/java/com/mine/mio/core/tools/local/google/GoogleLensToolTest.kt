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

    @Test
    fun `rejects outside-sandbox paths, traversal, and non-image files while allowing canonical in-sandbox PNG`() = runBlocking {
        val sandbox = File(tempDir, "sandbox").apply { mkdirs() }
        val outside = File(tempDir, "outside").apply { mkdirs() }
        val validPng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D,
        )
        val inSandboxPng = File(sandbox, "photo.png").apply { writeBytes(validPng) }
        val inSandboxSecret = File(sandbox, "server.json").apply { writeText("""{"apiKey":"sk-secret-123"}""") }
        val outsidePng = File(outside, "leak.png").apply { writeBytes(validPng) }
        val outsideSecret = File(outside, "passwd.txt").apply { writeText("root:x:0:0") }

        val deps = FakeGoogleDeps()
        val lens = googleTools(deps, bases = listOf(sandbox)).first { it.definition.name == "google_lens" }

        // Negative 1: outside-sandbox absolute path (even valid PNG) must be rejected
        val outsideAbsRes = lens.invoke(
            buildJsonObject { put("image_source", outsidePng.absolutePath) },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(outsideAbsRes.isError, "必须拒绝沙箱外绝对路径")

        // Negative 2: ../ traversal outside sandbox must be rejected
        val traversalRes = lens.invoke(
            buildJsonObject { put("image_source", "../outside/passwd.txt") },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(traversalRes.isError, "必须拒绝 .. 越界遍历")

        // Negative 3: file:// URI outside sandbox must be rejected
        val outsideUriRes = lens.invoke(
            buildJsonObject { put("image_source", "file://" + outsideSecret.absolutePath) },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(outsideUriRes.isError, "必须拒绝沙箱外 file:// URI")

        // Negative 4: non-image file inside sandbox must be rejected by magic bytes check
        val nonImgRes = lens.invoke(
            buildJsonObject { put("image_source", inSandboxSecret.name) },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(nonImgRes.isError, "必须拒绝沙箱内非图片文件，防止通过 R2/Lens 外泄配置")

        // Negative 5: non-image base64 must be rejected
        val badB64 = java.util.Base64.getEncoder().encodeToString("plain text secret payload".toByteArray())
        val badB64Res = lens.invoke(
            buildJsonObject { put("image_source", "data:image/png;base64,$badB64") },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(badB64Res.isError, "必须拒绝伪装成图片 base64 的文本载荷")
        assertEquals(0, deps.uploadedImages.size, "拒绝分支不得触发任何上传")
        assertEquals(0, deps.fetchedUrls.size, "拒绝分支不得触发任何公网抓取")

        // Positive: canonical in-sandbox PNG is accepted and uploaded
        val okRes = lens.invoke(
            buildJsonObject { put("image_source", inSandboxPng.name) },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertFalse(okRes.isError, okRes.text)
        assertEquals(1, deps.uploadedImages.size)
        assertEquals(validPng.size, deps.uploadedImages.single().size)

        // Verify supported magic formats
        val validBmp = ByteArray(26).also {
            it[0] = 0x42; it[1] = 0x4D // "BM"
            it[2] = 26                 // file size
            it[10] = 26                // pixel data offset (>= 14 + 12)
            it[14] = 12                // BITMAPCOREHEADER size
        }
        assertTrue(GoogleLensTool.isSupportedImageMagic(validPng))
        assertTrue(GoogleLensTool.isSupportedImageMagic(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertTrue(GoogleLensTool.isSupportedImageMagic("GIF89a...".toByteArray()))
        assertTrue(GoogleLensTool.isSupportedImageMagic("RIFF1234WEBP".toByteArray()))
        assertTrue(GoogleLensTool.isSupportedImageMagic(validBmp))
        assertTrue(GoogleLensTool.isSupportedImageMagic(byteArrayOf(0, 0, 0, 16) + "ftypavif".toByteArray()))
        assertFalse(GoogleLensTool.isSupportedImageMagic("""{"secret":"nope"}""".toByteArray()))
        assertFalse(
            GoogleLensTool.isSupportedImageMagic("BM_API_KEY=sk-secret-12345678901234567890".toByteArray()),
            "以 BM 开头的纯文本绝不可绕过 BMP 魔数校验",
        )

        // Negative 5b: oversized base64 rejected prior to decoding
        val oversizedB64 = "data:image/png;base64," + "A".repeat(GoogleLensTool.MAX_BASE64_CHARS + 64)
        val oversizedB64Res = lens.invoke(
            buildJsonObject { put("image_source", oversizedB64) },
            ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(oversizedB64Res.isError, "超限 Base64 必须在解码前直接拒绝")

        // Negative 5c: oversized mio-image:// local fallback file rejected by readBoundedBytes
        val oversizedMediaFile = File(tempDir, "huge-media.png").also { f ->
            java.io.RandomAccessFile(f, "rw").use { it.setLength(GoogleLensTool.MAX_LOCAL_BYTES + 1024L) }
        }
        val oversizedRef = "${LibraryImageReferencePrefix}huge-hash"
        val lensWithMedia = googleTools(
            deps,
            bases = listOf(sandbox),
            media = FakeMediaRepo(connected = false, localFiles = mapOf(oversizedRef to oversizedMediaFile)),
        ).first { it.definition.name == "google_lens" }
        val oversizedMediaRes = lensWithMedia.invoke(
            buildJsonObject { put("image_source", oversizedRef) },
            ToolCallContext(tool = lensWithMedia, name = lensWithMedia.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
        )
        assertTrue(oversizedMediaRes.isError, "超限 mio-image:// 文件必须被拦截")

        // Negative 6: UNC / SMB / file:// authority / NUL byte / sandbox symlink escape must never trigger upload
        val uncAndAuthority = listOf(
            "\\\\attacker\\share\\x.png",
            "//attacker/share/x.png",
            "file://attacker/share/x.png",
            "file:////attacker/share/x.png",
            "photo.png\u0000.txt",
        )
        for (bad in uncAndAuthority) {
            val r = lens.invoke(
                buildJsonObject { put("image_source", bad) },
                ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
            )
            assertTrue(r.isError, "GoogleLensTool 必须拒绝 UNC / file authority / NUL 路径：$bad")
        }
        val linkDir = File(sandbox, "escape_link")
        var linked = runCatching {
            java.nio.file.Files.createSymbolicLink(linkDir.toPath(), outside.toPath())
            true
        }.getOrDefault(false)
        if (!linked && System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            val proc = ProcessBuilder("cmd.exe", "/c", "mklink", "/J", linkDir.absolutePath, outside.absolutePath)
                .redirectErrorStream(true).start()
            proc.inputStream.use { it.readBytes() }
            linked = proc.waitFor() == 0 && linkDir.exists()
        }
        assertTrue(linked)
        try {
            val viaLink = lens.invoke(
                buildJsonObject { put("image_source", "escape_link/leak.png") },
                ToolCallContext(tool = lens, name = lens.definition.name, arguments = buildJsonObject {}, sessionId = "s3"),
            )
            assertTrue(viaLink.isError, "GoogleLensTool 必须拒绝经沙箱符号链接读取外部 PNG")
            assertEquals(1, deps.uploadedImages.size, "除前面唯一正例外不得再触发上传")
        } finally {
            runCatching { java.nio.file.Files.deleteIfExists(linkDir.toPath()) }
        }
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
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String): ChatMessage = error("unused")
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) = Unit
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage = error("unused")
        override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage = error("unused")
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
