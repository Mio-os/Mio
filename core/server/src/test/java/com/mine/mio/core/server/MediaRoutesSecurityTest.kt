package com.mine.mio.core.server

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SignedMediaUrlDto
import java.io.File
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.io.TempDir

class MediaRoutesSecurityTest {

    @TempDir
    lateinit var tempDir: File

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Test
    fun `scriptable and unknown media types are forced to octet-stream attachment with nosniff and sandbox csp`() = runBlocking {
        val repo = FakeMediaRepo(tempDir)
        val xssPayloads = listOf(
            "html" to "text/html",
            "html-charset" to "text/html; charset=utf-8",
            "svg" to "image/svg+xml",
            "xhtml" to "application/xhtml+xml",
            "js" to "application/javascript",
            "text-js" to "text/javascript",
            "xml" to "application/xml",
            "pdf" to "application/pdf",
            "missing" to null,
        )
        for ((ref, mime) in xssPayloads) {
            repo.put(ref, "<script>alert(document.domain)</script>".toByteArray(), mime)
        }

        val server = startServer(repo)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            for ((ref, _) in xssPayloads) {
                // Use signed URL (unauthenticated browser navigation vector for same-origin stored XSS)
                val signed = http.newCall(
                    Request.Builder().url("$base/media/sign?ref=$ref").header("Authorization", "Bearer tok-sec").get().build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<SignedMediaUrlDto>(resp.body.string())
                }

                http.newCall(
                    Request.Builder().url("http://127.0.0.1:${server.actualPort()}${signed.path}").get().build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code, "ref=$ref")
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim(), "ref=$ref")
                    assertEquals("attachment", resp.header("Content-Disposition"), "ref=$ref")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "ref=$ref")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "ref=$ref")
                }

                // Range 206 must also carry identical XSS defenses
                http.newCall(
                    Request.Builder()
                        .url("http://127.0.0.1:${server.actualPort()}${signed.path}")
                        .header("Range", "bytes=0-7")
                        .get()
                        .build(),
                ).execute().use { resp ->
                    assertEquals(206, resp.code, "range ref=$ref")
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim(), "range ref=$ref")
                    assertEquals("attachment", resp.header("Content-Disposition"), "range ref=$ref")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "range ref=$ref")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "range ref=$ref")
                }
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `safe non-scriptable image video audio types render inline with nosniff and sandbox csp`() = runBlocking {
        val repo = FakeMediaRepo(tempDir)
        val safeCases = listOf(
            "png" to "image/png",
            "jpeg" to "IMAGE/JPEG; charset=binary",
            "webp" to "image/webp",
            "gif" to "image/gif",
            "avif" to "image/avif",
            "bmp" to "image/bmp",
            "mp4" to "video/mp4",
            "mp3" to "audio/mpeg",
        )
        for ((ref, mime) in safeCases) {
            repo.put(ref, ByteArray(16) { it.toByte() }, mime)
        }

        val server = startServer(repo)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            for ((ref, rawMime) in safeCases) {
                val expectedMime = rawMime.substringBefore(';').trim().lowercase()
                http.newCall(
                    Request.Builder()
                        .url("$base/media/content?ref=$ref")
                        .header("Authorization", "Bearer tok-sec")
                        .get()
                        .build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code, "ref=$ref")
                    assertEquals(expectedMime, resp.header("Content-Type")?.substringBefore(';')?.trim(), "ref=$ref")
                    assertNull(resp.header("Content-Disposition"), "safe inline media must not force attachment: ref=$ref")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "ref=$ref")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "ref=$ref")
                    assertTrue(resp.body.bytes().size == 16)
                }
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `media sign, images info, and content allow valid upload files while rejecting host files, internal secrets, junctions, UNC, ADS, and bad base64`() = runBlocking {
        val dataDir = File(tempDir, "node-media-sec").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val uploadDir = File(dataDir, "upload").apply { mkdirs() }
        val mediaDir = File(uploadDir, "media").apply { mkdirs() }
        val outsideDir = File(tempDir, "outside-host").apply { mkdirs() }

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val validPng = File(uploadDir, "valid.png").apply { writeBytes(pngBytes) }
        val validUri = "file://${validPng.toURI().rawPath}"
        val outsideDb = File(outsideDir, "mio.db").apply { writeText("SQLITE_SECRET_BYTES") }
        val outsidePng = File(outsideDir, "outside.png").apply { writeBytes(pngBytes) }
        val r2Settings = File(mediaDir, "r2_settings.json").apply { writeText("""{"secret":"R2_SECRET"}""") }

        val escapeLink = File(uploadDir, "escape_dir")
        val linked = try {
            if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                ProcessBuilder("cmd", "/c", "mklink", "/J", escapeLink.absolutePath, outsideDir.absolutePath)
                    .redirectErrorStream(true).start().waitFor() == 0
            } else {
                Files.createSymbolicLink(escapeLink.toPath(), outsideDir.toPath())
                true
            }
        } catch (_: Exception) {
            false
        }
        assertTrue(linked, "Expected symlink or NTFS junction creation to succeed")

        val repo = FakeMediaRepo(uploadDir).apply {
            putExisting(validUri, validPng, "image/png")
            putExisting("file://${outsideDb.toURI().rawPath}", outsideDb, "image/png")
            putExisting("file://${outsidePng.toURI().rawPath}", outsidePng, "image/png")
            putExisting("file://${r2Settings.toURI().rawPath}", r2Settings, "image/png")
            putExisting("media/r2_settings.json", r2Settings, "image/png")
            putExisting("file://${File(escapeLink, "outside.png").toURI().rawPath}", File(escapeLink, "outside.png"), "image/png")
        }

        val server = startServer(repo, userProfileAvatarDir = avatarDir)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            val encValid = URLEncoder.encode(validUri, "UTF-8")

            // Positive: valid file inside upload/ succeeds across /media/sign, /media/images/info, and /media/content
            val signed = http.newCall(
                Request.Builder().url("$base/media/sign?ref=$encValid").header("Authorization", "Bearer tok-sec").get().build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<SignedMediaUrlDto>(resp.body.string())
            }
            http.newCall(
                Request.Builder().url("$base/media/images/info?ref=$encValid").header("Authorization", "Bearer tok-sec").get().build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            http.newCall(
                Request.Builder().url("http://127.0.0.1:${server.actualPort()}${signed.path}").get().build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }

            // Negative: host DB, outside image, junction escape, internal r2_settings.json, UNC/mixed-slash/authority, ADS
            val forbiddenRefs = listOf(
                "file://${outsideDb.toURI().rawPath}",
                "file://${outsidePng.toURI().rawPath}",
                "file://${File(escapeLink, "outside.png").toURI().rawPath}",
                "file://${r2Settings.toURI().rawPath}",
                "media/r2_settings.json",
                """\\attacker\share\a.png""",
                "//attacker/share/a.png",
                """\/attacker\share\a.png""",
                """/\attacker\share\a.png""",
                "file://attacker/share/a.png",
                "file:////attacker/share/a.png",
                "$validUri:Zone.Identifier",
            )
            for (badRef in forbiddenRefs) {
                val enc = URLEncoder.encode(badRef, "UTF-8")
                for (endpoint in listOf("sign", "images/info", "content")) {
                    http.newCall(
                        Request.Builder()
                            .url("$base/media/$endpoint?ref=$enc")
                            .header("Authorization", "Bearer tok-sec")
                            .get()
                            .build(),
                    ).execute().use { resp ->
                        val body = resp.body.string()
                        assertEquals(403, resp.code, "endpoint=/media/$endpoint ref=$badRef body=$body")
                        assertFalse(body.contains("SQLITE_SECRET_BYTES"))
                        assertFalse(body.contains("R2_SECRET"))
                    }
                }
            }

            // Negative: invalid base64 on /media/upload and /media/creations returns 400 (never 500)
            val jsonType = "application/json".toMediaType()
            http.newCall(
                Request.Builder()
                    .url("$base/media/upload")
                    .header("Authorization", "Bearer tok-sec")
                    .post("""{"name":"a.png","base64":"!!!not-valid-base64!!!"}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
                assertTrue(resp.body.string().contains("Invalid base64"))
            }
            val creationBody = ServerProtocol.json.encodeToString(
                com.mine.mio.core.server.api.MediaPublishCreationDto.serializer(),
                com.mine.mio.core.server.api.MediaPublishCreationDto(
                    base64 = "!!!bad!!!",
                    source = com.mine.mio.core.model.generation.ImageCreationSource(
                        mode = com.mine.mio.core.model.generation.ImageCreationMode.SIMPLE,
                        bindingId = "b1",
                        origin = com.mine.mio.core.model.generation.ImageCreationOrigin.LIBRARY,
                        prompt = "p",
                    ),
                ),
            )
            http.newCall(
                Request.Builder()
                    .url("$base/media/creations")
                    .header("Authorization", "Bearer tok-sec")
                    .post(creationBody.toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
                assertTrue(resp.body.string().contains("Invalid base64"))
            }
        } finally {
            server.close()
            escapeLink.delete()
        }
    }

    private fun startServer(
        mediaRepo: MediaRepository,
        userProfileAvatarDir: File? = null,
    ): MioHttpServer = MioHttpServer(
        config = ServerConfig(host = "127.0.0.1", port = 0, token = "tok-sec"),
        services = minimalServices(mediaRepo, userProfileAvatarDir),
    ).start()

    private class FakeMediaRepo(private val dir: File) : MediaRepository {
        private val files = linkedMapOf<String, Pair<File, String?>>()

        fun put(ref: String, bytes: ByteArray, mime: String?) {
            val file = File(dir, "$ref.bin").apply { writeBytes(bytes) }
            files[ref] = file to mime
        }

        fun putExisting(ref: String, file: File, mime: String?) {
            files[ref] = file to mime
        }

        override val settings: StateFlow<MediaSettings> = MutableStateFlow(MediaSettings())
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) {}
        override suspend fun testConnection() {}
        override suspend fun setCloudOutput(enabled: Boolean) {}
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = false
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) {}
        override suspend fun outboundImageUrl(reference: String) = ""
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = error("unused")
        override fun images(): Flow<List<MediaImageEntry>> = flowOf(emptyList())
        override suspend fun imageInfo(reference: String): MediaImageInfo {
            val (file, mime) = files[reference] ?: error("missing $reference")
            return MediaImageInfo(title = reference, localFile = file, mime = mime, sizeBytes = file.length())
        }
        override fun imageLink(reference: String): Flow<MediaLink?> = flowOf(null)
        override suspend fun refreshImageLink(reference: String) = MediaLink("")
        override suspend fun previewUrl(reference: String) = ""
        override suspend fun localCopy(reference: String): File? = files[reference]?.first
        override suspend fun saveLocal(reference: String): File = files.getValue(reference).first
        override suspend fun restoreOriginal(reference: String, image: ImageBytes): File = error("unused")
        override fun observeImageStorage(): Flow<GalleryImageStorage> = flowOf(GalleryImageStorage(0, 0L))
        override suspend fun exportBase64(reference: String, destination: OutputStream) {}
    }

    private fun minimalServices(mediaRepo: MediaRepository, userProfileAvatarDir: File? = null) = MioServerServices(
        providers = object : ProviderRepository {
            override val providers: Flow<List<Provider>> = flowOf(emptyList())
            override suspend fun getById(id: String): Provider? = null
            override suspend fun upsert(provider: Provider) {}
            override suspend fun delete(id: String) {}
            override suspend fun reorder(orderedIds: List<String>) {}
        },
        models = object : ModelRepository {
            override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
            override fun modelsSnapshot(): List<ModelInfo> = emptyList()
            override suspend fun getById(id: String): ModelInfo? = null
            override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
            override suspend fun upsert(model: ModelInfo) {}
            override suspend fun delete(id: String) {}
        },
        assistants = object : AssistantRepository {
            override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
            override fun assistantsSnapshot(): List<Assistant> = emptyList()
            override suspend fun assistantsNow(): List<Assistant> = emptyList()
            override suspend fun getById(id: String): Assistant? = null
            override suspend fun upsert(assistant: Assistant) {}
            override suspend fun delete(id: String) {}
            override suspend fun copy(id: String): Assistant? = null
        },
        sessions = object : SessionRepository {
            override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
            override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
            override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
            override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
            override suspend fun mainSessionIds(): List<String> = emptyList()
            override suspend fun getById(id: String): ChatSession? = null
            override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
            override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
            override suspend fun upsert(session: ChatSession) {}
            override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {}
            override suspend fun delete(id: String) {}
            override suspend fun delete(ids: List<String>) {}
            override suspend fun setPinned(id: String, pinned: Boolean) {}
            override suspend fun setPinned(ids: List<String>, pinned: Boolean) {}
            override suspend fun rename(id: String, title: String) {}
            override suspend fun touch(id: String) {}
            override suspend fun sweepOrphanChildren() {}
            override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
            override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
        },
        messages = object : MessageRepository {
            override suspend fun getTimeline(sessionId: String) = SessionTimeline(emptyList(), emptyMap())
            override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest) =
                TimelineWindow(getTimeline(sessionId), false, 0, null)
            override suspend fun hasAnyMessage(sessionId: String) = false
            override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) =
                ChatMessage(id = id, role = ChatRole.User, parts = parts, source = source)
            override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {}
            override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
                ChatMessage(id = groupId, role = ChatRole.Assistant, parts = emptyList())
            override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
            override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
            override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
                ChatMessage(id = id, role = ChatRole.Assistant, parts = emptyList())
            override suspend fun unfoldSummary(summaryId: String) {}
            override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
            override suspend fun selectVersion(messageId: String) {}
            override suspend fun delete(messageId: String) {}
            override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) =
                ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
            override suspend fun resetAfter(messageId: String) {}
        },
        config = object : ConfigRepository {
            override fun observeGlobal(): Flow<SessionConfig> = flowOf(SessionConfig())
            override suspend fun global(): SessionConfig = SessionConfig()
            override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {}
        },
        selection = object : SelectionStore {
            override val modelId: Flow<String> = flowOf("")
            override val assistantId: Flow<String> = flowOf("")
            override val sessionId: Flow<String> = flowOf("")
            override suspend fun setModelId(id: String) {}
            override suspend fun setAssistantId(id: String) {}
            override suspend fun setSessionId(id: String) {}
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {}
            override fun startupSnapshot() = StartupSnapshot("", "", "")
            override fun syncStartupMirror(snapshot: StartupSnapshot) {}
        },
        sessionSend = object : SessionSendCommands {
            override suspend fun create(input: NewChat): ChatSession = ChatSession(id = "s1", title = "", assistantId = "")
            override suspend fun send(input: SendChat): SendChatResult = SendChatResult.Rejected("unused")
        },
        media = mediaRepo,
        userProfileAvatarDir = userProfileAvatarDir,
    )
}
