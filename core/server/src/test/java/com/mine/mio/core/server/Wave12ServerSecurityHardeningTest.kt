package com.mine.mio.core.server

import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.WORKENV_READ_MAX_BYTES
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.server.api.AsrTranscribeRequestDto
import com.mine.mio.core.server.api.GeminiVoiceReplicateRequestDto
import com.mine.mio.core.server.api.KnowledgeUploadDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.WorkEnvImportDto
import com.mine.mio.core.server.routes.MAX_UI_ASSET_BYTES
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.junit.jupiter.api.io.TempDir

class Wave12ServerSecurityHardeningTest {

    @TempDir
    lateinit var tempDir: File

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json".toMediaType()

    @Test
    fun `plugin routes validate plugin ids, block external removeSource and UNC paths, and bound stage-zip and ui-asset with 413`() = runBlocking {
        val pluginsRoot = File(tempDir, "plugins").apply { mkdirs() }
        val dataMarker = File(pluginsRoot, ".data/keep/config.json").apply {
            parentFile?.mkdirs()
            writeText("""{"keep":true}""")
        }
        val externalPlugin = File(tempDir, "external-dir").apply { mkdirs() }
        File(externalPlugin, "manifest.json").writeText(
            """{"id":"ext_http","name":"Ext","version":"1.0.0","ui":{"title":"UI","entry":"ui/index.html"},"tools":[{"name":"ext_fn","description":"fn"}]}""",
        )
        File(externalPlugin, "main.js").writeText("function ext_fn() { return 'ok'; }")
        File(externalPlugin, "ui/index.html").apply {
            parentFile?.mkdirs()
            writeText("<h1>ok</h1>")
        }
        val victimFile = File(externalPlugin, "important.txt").apply { writeText("KEEP_ME") }

        val manager = PluginManager(pluginsRoot)
        manager.installFrom(externalPlugin, emptySet(), removeSource = false)
        // Create an oversized (> MAX_UI_ASSET_BYTES) UI asset inside the installed plugin
        val hugeUiAsset = File(pluginsRoot, "ext_http/ui/huge.bin")
        RandomAccessFile(hugeUiAsset, "rw").use { it.setLength(MAX_UI_ASSET_BYTES.toLong() + 1024L) }

        val server = startServer(plugins = manager)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // Invalid plugin IDs (.data, .staging, state/enabled/ui_enabled.json, CON/NUL, a..b, colon, trailing dot) -> 400
            manager.setEnabled("ext_http", false)
            val stateFile = File(pluginsRoot, PluginManager.STATE_FILE)
            assertTrue(stateFile.isFile)
            for (badId in listOf(".data", ".staging", "state.json", "enabled.json", "ui_enabled.json", "CON", "NUL", "a..b", "bad:id", "trailing.")) {
                http.newCall(authReq("$base/plugins/$badId").delete().build()).execute().use { resp ->
                    assertEquals(400, resp.code, "DELETE /plugins/$badId")
                }
                http.newCall(
                    authReq("$base/plugins/$badId/enabled").patch("""{"enabled":false}""".toRequestBody(jsonType)).build(),
                ).execute().use { resp ->
                    assertEquals(400, resp.code, "PATCH /plugins/$badId/enabled")
                }
                http.newCall(
                    authReq("$base/plugins/$badId/ui-enabled").patch("""{"enabled":false}""".toRequestBody(jsonType)).build(),
                ).execute().use { resp ->
                    assertEquals(400, resp.code, "PATCH /plugins/$badId/ui-enabled")
                }
            }
            assertTrue(stateFile.isFile, "DELETE /plugins/state.json must never delete state.json")
            assertFalse(manager.plugins.value.first { it.manifest.id == "ext_http" }.enabled, "disabled plugin must stay disabled")
            manager.setEnabled("ext_http", true)
            // Raw HTTP wire request for literal %2e%2e (bypassing OkHttp client dot-segment normalization) -> 400
            java.net.Socket("127.0.0.1", server.actualPort()).use { sock ->
                sock.soTimeout = 5_000
                val rawReq = "DELETE /api/v1/plugins/%2e%2e HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer tok-w12\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(rawReq.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val statusLine = sock.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue(statusLine.contains(" 400 ") || statusLine.contains(" 404 "), "raw %2e%2e must be rejected: $statusLine")
            }
            assertTrue(dataMarker.isFile, "DELETE /plugins/.data must never touch .data")

            // POST /plugins/install with external dir + removeSource=true -> 400 without deleting external dir
            val escapedPath = externalPlugin.absolutePath.replace("\\", "\\\\")
            http.newCall(
                authReq("$base/plugins/install")
                    .post("""{"stagingPath":"$escapedPath","removeSource":true}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
            }
            assertTrue(externalPlugin.isDirectory && victimFile.isFile, "External dir must survive rejected HTTP install")

            // POST /plugins/install with UNC path -> 400
            http.newCall(
                authReq("$base/plugins/install")
                    .post("""{"stagingPath":"\\\\attacker\\share\\plugin","removeSource":false}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
            }

            // POST /plugins/stage-zip exceeding MAX_ZIP_BYTES -> 413 PAYLOAD_TOO_LARGE (both declared and chunked)
            val tooLargeLen = PluginManager.MAX_ZIP_BYTES.toLong() + 1L
            http.newCall(
                authReq("$base/plugins/stage-zip")
                    .post(streamingOversizedBody(totalBytes = tooLargeLen, declaredLength = tooLargeLen))
                    .build(),
            ).execute().use { resp ->
                assertEquals(413, resp.code)
                assertTrue(resp.body.string().contains("PAYLOAD_TOO_LARGE"))
            }
            http.newCall(
                authReq("$base/plugins/stage-zip")
                    .post(streamingOversizedBody(totalBytes = PluginManager.MAX_ZIP_BYTES.toLong() + 65_536L, declaredLength = -1L))
                    .build(),
            ).execute().use { resp ->
                assertEquals(413, resp.code)
                assertTrue(resp.body.string().contains("PAYLOAD_TOO_LARGE"))
            }

            // GET /plugins/ext_http/ui-asset for >16 MiB file -> 413 PAYLOAD_TOO_LARGE (bounded read)
            http.newCall(authReq("$base/plugins/ext_http/ui-asset?path=ui/huge.bin").get().build()).execute().use { resp ->
                assertEquals(413, resp.code)
                assertTrue(resp.body.string().contains("PAYLOAD_TOO_LARGE"))
            }
            // Positive: small UI asset succeeds with 200
            http.newCall(authReq("$base/plugins/ext_http/ui-asset?path=ui/index.html").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `export-zip, backup export, and video file emit security headers, maxBytes is clamped, and malformed base64 returns 400`() = runBlocking {
        val lastFileMaxBytes = AtomicInteger(-1)
        val lastWorkEnvMaxBytes = AtomicInteger(-1)
        val videoFile = File(tempDir, "clip.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())) }

        val nodeFiles = object : NodeFileRepository {
            override suspend fun stat(path: String): NodeFileStat? = null
            override suspend fun readText(path: String, maxBytes: Int): NodeFileText {
                lastFileMaxBytes.set(maxBytes)
                return NodeFileText(path = path, name = "a.txt", text = "ok", encoding = "UTF-8", totalBytes = 2L, truncated = false)
            }
            override suspend fun openLocalCopy(path: String): File? = null
        }
        val workEnvFiles = object : WorkEnvFileRepository {
            override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = emptyList()
            override suspend fun exportTo(envId: String, relPath: String, dest: File): Boolean = false
            override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText {
                lastWorkEnvMaxBytes.set(maxBytes)
                return WorkEnvFileText(text = "ok", truncated = false, totalBytes = 2L)
            }
            override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String = "ok"
            override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean = false
            override suspend fun delete(envId: String, relPath: String): Boolean = false
            override suspend fun writeText(envId: String, relPath: String, content: String, encodingName: String): Boolean = false
            override suspend fun openWindowed(envId: String, relPath: String): WindowedTextSource? = null
            override suspend fun exportZip(envId: String): ByteArray = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
            override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
            override suspend fun capabilities(): WorkEnvCapability = error("unused")
        }
        val backupRepo = object : DataBackupRepository {
            override suspend fun estimate(): DataBackupEstimate = DataBackupEstimate(0L, emptyList())
            override suspend fun inspect(input: InputStream): DataBackupInspection = error("unused")
            override suspend fun exportTo(output: OutputStream, onProgress: (DataBackupProgress) -> Unit): DataBackupResult {
                output.write(byteArrayOf(0x50, 0x4B, 0x05, 0x06))
                return DataBackupResult.Exported(4L)
            }
            override suspend fun importFrom(input: InputStream, onProgress: (DataBackupProgress) -> Unit): DataBackupResult = error("unused")
            override fun cancel() {}
        }
        val videoService = object : VideoGenerationService {
            private val task = VideoTask(
                id = "v1", owner = "s1", prompt = "hi", profileName = "p",
                phase = VideoPhase.DONE, detail = "", updated = 1L, durationMs = 1000L,
            )
            override val tasks: Flow<List<VideoTask>> = flowOf(listOf(task))
            override fun observe(id: String): Flow<VideoTask?> = flowOf(if (id == "v1") task else null)
            override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String) = task
            override suspend fun find(id: String, owner: String): VideoTask? = if (id == "v1") task else null
            override suspend fun stopTracking(id: String) {}
            override suspend fun resume(id: String) {}
            override suspend fun removeWork(id: String) {}
            override fun file(task: VideoTask): File = videoFile
        }
        val knowledgeIndex = object : KnowledgeIndexRepository {
            override fun documents(kbId: String): Flow<List<KnowledgeDocument>> = flowOf(emptyList())
            override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {}
            override suspend fun renameDocument(docId: String, name: String) {}
            override suspend fun deleteDocument(docId: String) {}
            override suspend fun retryDocument(docId: String) {}
            override suspend fun rebuild(kbId: String) {}
            override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = KnowledgeSearchResult()
            override suspend fun readDocumentSource(docId: String) = null
            override suspend fun staleCount(kbId: String): Int = 0
        }
        val asrRepo = object : AsrRepository {
            override suspend fun transcribe(
                provider: Provider,
                modelName: String,
                audio: ByteArray,
                fileName: String,
                language: String,
                prompt: String,
                protocol: VoiceProtocol,
            ) = "ok"
        }
        val geminiVoices = object : GeminiVoicesRepository {
            override suspend fun list(profile: VoiceProfile) = emptyList<com.mine.mio.core.domain.repository.GeminiVoice>()
            override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray) = error("must not run on bad base64")
        }

        val server = startServer(
            nodeFiles = nodeFiles,
            workEnvFiles = workEnvFiles,
            dataBackup = backupRepo,
            videoGeneration = videoService,
            knowledgeIndex = knowledgeIndex,
            asr = asrRepo,
            geminiVoices = geminiVoices,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // 1. Export ZIP & backup headers
            http.newCall(authReq("$base/backup/export").post(ByteArray(0).toRequestBody(null)).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("attachment", resp.header("Content-Disposition"))
            }
            http.newCall(authReq("$base/workenvs/env-1/export-zip").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("attachment", resp.header("Content-Disposition"))
            }

            // 2. Video file headers
            http.newCall(authReq("$base/creation/videos/v1/file").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }

            // 3. Clamped maxBytes on /files/text & /workenvs/{id}/files/text (<= 0 falls back to default MAX, positive capped at MAX) + UNC 403
            http.newCall(authReq("$base/files/text?path=ok.txt&maxBytes=999999999").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(NODE_FILE_READ_MAX_BYTES, lastFileMaxBytes.get())
            }
            http.newCall(authReq("$base/files/text?path=ok.txt&maxBytes=0").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(NODE_FILE_READ_MAX_BYTES, lastFileMaxBytes.get())
            }
            http.newCall(authReq("$base/files/text?path=ok.txt&maxBytes=-10").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(NODE_FILE_READ_MAX_BYTES, lastFileMaxBytes.get())
            }
            http.newCall(authReq("$base/files/text?path=ok.txt&maxBytes=4").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(4, lastFileMaxBytes.get())
            }
            http.newCall(authReq("$base/workenvs/env-1/files/text?path=ok.txt&maxBytes=999999999").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(WORKENV_READ_MAX_BYTES, lastWorkEnvMaxBytes.get())
            }
            http.newCall(authReq("$base/workenvs/env-1/files/text?path=ok.txt&maxBytes=0").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(WORKENV_READ_MAX_BYTES, lastWorkEnvMaxBytes.get())
            }
            http.newCall(authReq("$base/workenvs/env-1/files/text?path=ok.txt&maxBytes=-5").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(WORKENV_READ_MAX_BYTES, lastWorkEnvMaxBytes.get())
            }
            http.newCall(authReq("$base/workenvs/env-1/files/text?path=ok.txt&maxBytes=4").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(4, lastWorkEnvMaxBytes.get())
            }
            val uncParam = URLEncoder.encode("""\\attacker\share\a.txt""", "UTF-8")
            for (ep in listOf("stat", "text", "raw")) {
                http.newCall(authReq("$base/files/$ep?path=$uncParam").get().build()).execute().use { resp ->
                    assertEquals(403, resp.code, "/files/$ep must reject UNC path")
                }
            }

            // 4. Malformed Base64 returns 400 Bad Request across WorkEnv, Knowledge, ASR, and Gemini voice replicate
            val workEnvImportJson = ServerProtocol.json.encodeToString(
                WorkEnvImportDto.serializer(),
                WorkEnvImportDto(relDir = "", name = "a.txt", base64 = "!!!bad!!!"),
            )
            http.newCall(
                authReq("$base/workenvs/env-1/files/import").post(workEnvImportJson.toRequestBody(jsonType)).build(),
            ).execute().use {
                assertEquals(400, it.code, "workenv import bad base64")
                assertTrue(it.body.string().contains("Invalid base64"))
            }

            val knowledgeJson = ServerProtocol.json.encodeToString(
                KnowledgeUploadDto.serializer(),
                KnowledgeUploadDto(fileName = "a.txt", mime = "text/plain", base64 = "!!!bad!!!"),
            )
            http.newCall(
                authReq("$base/knowledge/bases/kb1/documents").post(knowledgeJson.toRequestBody(jsonType)).build(),
            ).execute().use {
                assertEquals(400, it.code, "knowledge upload bad base64")
                assertTrue(it.body.string().contains("Invalid base64"))
            }

            val asrJson = ServerProtocol.json.encodeToString(
                AsrTranscribeRequestDto.serializer(),
                AsrTranscribeRequestDto(
                    provider = Provider(id = "p1", name = "P", type = ProviderType.OpenAI, baseUrl = "https://api.example.com"),
                    modelName = "whisper",
                    audioBase64 = "!!!bad!!!",
                ),
            )
            http.newCall(
                authReq("$base/voice/asr/transcribe").post(asrJson.toRequestBody(jsonType)).build(),
            ).execute().use {
                assertEquals(400, it.code, "asr bad base64")
                assertTrue(it.body.string().contains("Invalid base64"))
            }

            val geminiJson = ServerProtocol.json.encodeToString(
                GeminiVoiceReplicateRequestDto.serializer(),
                GeminiVoiceReplicateRequestDto(
                    profile = VoiceProfile(id = "vp1", name = "V", baseUrl = "https://api.example.com", model = "m"),
                    name = "v",
                    sampleBase64 = "!!!bad!!!",
                    consentBase64 = "AA==",
                ),
            )
            http.newCall(
                authReq("$base/voice/gemini/replicate").post(geminiJson.toRequestBody(jsonType)).build(),
            ).execute().use {
                assertEquals(400, it.code, "gemini replicate bad base64")
                assertTrue(it.body.string().contains("Invalid base64"))
            }
        } finally {
            server.close()
        }
    }

    private fun authReq(url: String): Request.Builder =
        Request.Builder().url(url).header("Authorization", "Bearer tok-w12")

    private fun streamingOversizedBody(totalBytes: Long, declaredLength: Long): RequestBody = object : RequestBody() {
        override fun contentType(): MediaType = "application/octet-stream".toMediaType()
        override fun contentLength(): Long = declaredLength
        override fun writeTo(sink: BufferedSink) {
            val chunk = ByteArray(64 * 1024) { 0x41 }
            var remaining = totalBytes
            while (remaining > 0L) {
                val n = minOf(chunk.size.toLong(), remaining).toInt()
                try {
                    sink.write(chunk, 0, n)
                    sink.flush()
                } catch (_: Throwable) {
                    return
                }
                remaining -= n
            }
        }
    }

    private fun startServer(
        plugins: PluginManager? = null,
        nodeFiles: NodeFileRepository? = null,
        workEnvFiles: WorkEnvFileRepository? = null,
        dataBackup: DataBackupRepository? = null,
        videoGeneration: VideoGenerationService? = null,
        knowledgeIndex: KnowledgeIndexRepository? = null,
        asr: AsrRepository? = null,
        geminiVoices: GeminiVoicesRepository? = null,
    ): MioHttpServer = MioHttpServer(
        config = ServerConfig(host = "127.0.0.1", port = 0, token = "tok-w12"),
        services = MioServerServices(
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
            plugins = plugins,
            nodeFiles = nodeFiles,
            workEnvFiles = workEnvFiles,
            dataBackup = dataBackup,
            videoGeneration = videoGeneration,
            knowledgeIndex = knowledgeIndex,
            asr = asr,
            geminiVoices = geminiVoices,
        ),
    ).start()
}
