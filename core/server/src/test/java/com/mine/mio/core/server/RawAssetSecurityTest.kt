package com.mine.mio.core.server

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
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
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginStore
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.io.TempDir

class RawAssetSecurityTest {

    @TempDir
    lateinit var tempDir: File

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Test
    fun `files raw neutralizes scriptable pdf and fallback binary types across 200, 206, 304 while preserving safe inline media`() = runBlocking {
        val nodeFiles = FakeNodeFiles(tempDir)
        val xssCases = listOf(
            Triple("evil.html", "text/html", "<script>alert(1)</script>".toByteArray()),
            Triple("evil-charset.html", "text/html; charset=utf-8", "<html></html>".toByteArray()),
            Triple("evil-plain-ext.html", "text/plain", "<html><script>1</script></html>".toByteArray()),
            Triple("evil.svg", "image/svg+xml", "<svg onload='alert(1)'/>".toByteArray()),
            Triple("evil-plain.svg", "text/plain", "<svg onload='alert(1)'/>".toByteArray()),
            Triple("evil.xml", "application/xml", "<?xml version='1.0'?><x/>".toByteArray()),
            Triple("evil.js", "application/javascript", "fetch('/api/v1/providers')".toByteArray()),
            Triple("evil-text.js", "text/javascript", "alert(1)".toByteArray()),
            Triple("evil.pdf", "application/pdf", "%PDF-1.7\n1 0 obj<<>>endobj".toByteArray()),
            Triple("payload.bin", "application/octet-stream", "raw-binary".toByteArray()),
            Triple("empty-mime.dat", "", "unknown-bytes".toByteArray()),
        )
        for ((name, mime, bytes) in xssCases) {
            nodeFiles.put(name, mime, bytes)
        }
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        nodeFiles.put("ok.png", "image/png", pngBytes)
        nodeFiles.put("photo.jpg", "IMAGE/JPEG; charset=binary", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))

        val server = startServer(nodeFiles = nodeFiles)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            for ((name, _, _) in xssCases) {
                var etag: String?
                http.newCall(authGet("$base/files/raw?path=$name")).execute().use { resp ->
                    assertEquals(200, resp.code, "file=$name")
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim(), "file=$name")
                    assertEquals("attachment", resp.header("Content-Disposition"), "file=$name")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "file=$name")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "file=$name")
                    etag = resp.header("ETag")
                }

                http.newCall(authGet("$base/files/raw?path=$name").newBuilder().header("Range", "bytes=0-3").build()).execute().use { resp ->
                    assertEquals(206, resp.code, "range file=$name")
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim(), "range file=$name")
                    assertEquals("attachment", resp.header("Content-Disposition"), "range file=$name")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "range file=$name")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "range file=$name")
                }

                val resolvedEtag = assertNotNull(etag)
                http.newCall(authGet("$base/files/raw?path=$name").newBuilder().header("If-None-Match", resolvedEtag).build()).execute().use { resp ->
                    assertEquals(304, resp.code, "304 file=$name")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "304 file=$name")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "304 file=$name")
                }
            }

            // Positive: safe inline image preserves image/png and image/jpeg without attachment
            http.newCall(authGet("$base/files/raw?path=ok.png")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
                assertEquals(pngBytes.size, resp.body.bytes().size)
            }
            http.newCall(authGet("$base/files/raw?path=photo.jpg")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/jpeg", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `workenvs files raw and assistant asset neutralize html svg xml js pdf and bin while preserving png inline`() = runBlocking {
        val workEnvFiles = FakeWorkEnvFiles()
        val dangerousWorkEnvFiles = listOf(
            "evil.html" to "<html><script>alert(document.cookie)</script></html>".toByteArray(),
            "evil.svg" to "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>".toByteArray(),
            "evil.xml" to "<?xml version='1.0'?><x/>".toByteArray(),
            "evil.js" to "fetch('/api/v1/providers')".toByteArray(),
            "evil.pdf" to "%PDF-1.7\n1 0 obj<<>>endobj".toByteArray(),
            "payload.bin" to "raw-binary-fallback".toByteArray(),
        )
        for ((rel, bytes) in dangerousWorkEnvFiles) {
            workEnvFiles.put(rel, bytes)
        }
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        workEnvFiles.put("ok.png", pngBytes)

        val avatarDir = File(tempDir, "avatars").apply { mkdirs() }
        val assistantAssetsDir = File(tempDir, "assistant_assets").apply { mkdirs() }
        val svgAvatar = File(assistantAssetsDir, "evil.svg").apply { writeText("<svg onload='alert(1)'/>") }
        val pngAvatar = File(assistantAssetsDir, "ok.png").apply { writeBytes(pngBytes) }
        val assistants = mapOf(
            "a-svg" to Assistant(id = "a-svg", name = "Bad", avatar = svgAvatar.absolutePath),
            "a-png" to Assistant(id = "a-png", name = "Good", avatar = pngAvatar.absolutePath),
        )

        val server = startServer(
            workEnvFiles = workEnvFiles,
            assistantsById = assistants,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            for ((rel, _) in dangerousWorkEnvFiles) {
                http.newCall(authGet("$base/workenvs/env-1/files/raw?path=$rel")).execute().use { resp ->
                    assertEquals(200, resp.code, "workenv rel=$rel")
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim(), "workenv rel=$rel")
                    assertEquals("attachment", resp.header("Content-Disposition"), "workenv rel=$rel")
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"), "workenv rel=$rel")
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"), "workenv rel=$rel")
                }
            }
            http.newCall(authGet("$base/workenvs/env-1/files/raw?path=ok.png")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }

            // Assistant asset: SVG avatar downgraded to attachment, PNG avatar inline with nosniff + sandbox CSP
            http.newCall(authGet("$base/assistants/a-svg/asset/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertEquals("attachment", resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }
            http.newCall(authGet("$base/assistants/a-png/asset/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `plugin ui asset emits opaque sandbox csp without allow-same-origin and blocks disabled plugins and dot data`() = runBlocking {
        val pluginsRoot = File(tempDir, "plugins")
        val staging = File(tempDir, "staging/csp_demo").apply { mkdirs() }
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "csp_demo",
              "name": "CSP Demo",
              "version": "1.0.0",
              "ui": { "title": "CSP Demo UI", "entry": "ui/index.html" },
              "tools": [{ "name": "csp_ping", "description": "ping" }]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText("function csp_ping() { return 'pong'; }")
        File(staging, "ui/index.html").apply {
            parentFile?.mkdirs()
            writeText("<!doctype html><html><body><h1>Sandboxed</h1></body></html>")
        }

        val manager = PluginManager(pluginsRoot)
        manager.installFrom(staging, existingToolNames = emptySet(), removeSource = false)
        File(pluginsRoot, "csp_demo/.data/secret.json").apply {
            parentFile?.mkdirs()
            writeText("""{"secret":true}""")
        }

        val server = startServer(plugins = manager)
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // Positive: enabled plugin UI asset returns HTML + nosniff + opaque sandbox CSP (strictly NO allow-same-origin)
            http.newCall(authGet("$base/plugins/csp_demo/ui-asset?path=ui/index.html")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("text/html", resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase())
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                val csp = resp.header("Content-Security-Policy")
                assertEquals("sandbox allow-scripts allow-forms", csp)
                assertFalse(csp.orEmpty().contains("allow-same-origin"), "Plugin UI CSP must never grant allow-same-origin")
                assertTrue(resp.body.string().contains("Sandboxed"))
            }

            // Negative 1: .data, case-variant .DATA, Windows NTFS trailing dot/space, and traversal must be blocked
            for (badPath in listOf(
                ".data/secret.json",
                ".DATA/secret.json",
                ".data./secret.json",
                ".DATA./secret.json",
                ".data%20/secret.json",
                "../state.json",
            )) {
                http.newCall(authGet("$base/plugins/csp_demo/ui-asset?path=$badPath")).execute().use { resp ->
                    assertEquals(404, resp.code, "badPath=$badPath")
                }
            }

            // Negative 1b: internal symlink / Windows NTFS directory junction ui/leak_dir -> .data must be blocked post-canonicalization
            val leakLink = File(pluginsRoot, "csp_demo/ui/leak_dir")
            val dataDir = File(pluginsRoot, "csp_demo/.data")
            val linkCreated = try {
                if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                    ProcessBuilder("cmd", "/c", "mklink", "/J", leakLink.absolutePath, dataDir.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                        .waitFor() == 0
                } else {
                    java.nio.file.Files.createSymbolicLink(leakLink.toPath(), dataDir.toPath())
                    true
                }
            } catch (_: Exception) {
                false
            }
            assertTrue(linkCreated, "Expected test environment to create symlink or NTFS directory junction")
            try {
                http.newCall(authGet("$base/plugins/csp_demo/ui-asset?path=ui/leak_dir/secret.json")).execute().use { resp ->
                    assertEquals(404, resp.code, "junction/symlink pointing to .data must be rejected")
                }
            } finally {
                leakLink.delete()
            }

            // Negative 2: uiEnabled=false -> 403 Forbidden
            manager.setUiEnabled("csp_demo", false)
            http.newCall(authGet("$base/plugins/csp_demo/ui-asset?path=ui/index.html")).execute().use { resp ->
                assertEquals(403, resp.code)
                assertTrue(resp.body.string().contains("PLUGIN_UI_DISABLED"))
            }

            // Negative 3: enabled=false (even with uiEnabled=true) -> 403 Forbidden
            manager.setUiEnabled("csp_demo", true)
            manager.setEnabled("csp_demo", false)
            http.newCall(authGet("$base/plugins/csp_demo/ui-asset?path=ui/index.html")).execute().use { resp ->
                assertEquals(403, resp.code)
                assertTrue(resp.body.string().contains("PLUGIN_UI_DISABLED"))
            }

            // Negative 4: unknown plugin -> 404
            http.newCall(authGet("$base/plugins/missing_plugin/ui-asset?path=ui/index.html")).execute().use { resp ->
                assertEquals(404, resp.code)
            }

            // Negative 5: Windows NTFS trailing-dot / trailing-space extensions still force attachment
            val dotHtml = com.mine.mio.core.server.routes.resolveSafeRawFileHeaders("text/plain", "evil.html.")
            assertTrue(dotHtml.forceAttachment)
            assertEquals("application/octet-stream", dotHtml.contentType.toString())
            val spaceSvg = com.mine.mio.core.server.routes.resolveSafeRawFileHeaders("text/plain", "evil.svg ")
            assertTrue(spaceSvg.forceAttachment)
            assertEquals("application/octet-stream", spaceSvg.contentType.toString())
        } finally {
            server.close()
        }
    }

    private fun authGet(url: String): Request =
        Request.Builder().url(url).header("Authorization", "Bearer tok-raw-sec").get().build()

    private fun startServer(
        nodeFiles: NodeFileRepository? = null,
        workEnvFiles: WorkEnvFileRepository? = null,
        plugins: PluginStore? = null,
        assistantsById: Map<String, Assistant> = emptyMap(),
        userProfileAvatarDir: File? = null,
    ): MioHttpServer = MioHttpServer(
        config = ServerConfig(host = "127.0.0.1", port = 0, token = "tok-raw-sec"),
        services = minimalServices(nodeFiles, workEnvFiles, plugins, assistantsById, userProfileAvatarDir),
    ).start()

    private class FakeNodeFiles(private val dir: File) : NodeFileRepository {
        private val entries = linkedMapOf<String, Pair<File, NodeFileStat>>()

        fun put(name: String, mime: String, bytes: ByteArray) {
            val file = File(dir, "nf-$name").apply { writeBytes(bytes) }
            entries[name] = file to NodeFileStat(
                path = name,
                name = name,
                sizeBytes = bytes.size.toLong(),
                mimeType = mime,
                isText = mime.startsWith("text/"),
                lastModified = file.lastModified(),
                etag = "\"etag-$name-${bytes.size}\"",
            )
        }

        override suspend fun stat(path: String): NodeFileStat? = entries[path]?.second
        override suspend fun readText(path: String, maxBytes: Int): NodeFileText? = null
        override suspend fun openLocalCopy(path: String): File? = entries[path]?.first
    }

    private class FakeWorkEnvFiles : WorkEnvFileRepository {
        private val files = linkedMapOf<String, ByteArray>()

        fun put(relPath: String, bytes: ByteArray) {
            files[relPath] = bytes
        }

        override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = emptyList()
        override suspend fun exportTo(envId: String, relPath: String, dest: File): Boolean {
            val bytes = files[relPath] ?: return false
            dest.writeBytes(bytes)
            return true
        }
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? = null
        override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? = null
        override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean = false
        override suspend fun delete(envId: String, relPath: String): Boolean = false
        override suspend fun writeText(envId: String, relPath: String, content: String, encodingName: String): Boolean = false
        override suspend fun openWindowed(envId: String, relPath: String): WindowedTextSource? = null
        override suspend fun exportZip(envId: String): ByteArray? = null
        override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
        override suspend fun capabilities(): WorkEnvCapability = error("unused")
    }

    private fun minimalServices(
        nodeFiles: NodeFileRepository?,
        workEnvFiles: WorkEnvFileRepository?,
        plugins: PluginStore?,
        assistantsById: Map<String, Assistant>,
        userProfileAvatarDir: File?,
    ) = MioServerServices(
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
            override val assistants: Flow<List<Assistant>> = flowOf(assistantsById.values.toList())
            override fun assistantsSnapshot(): List<Assistant> = assistantsById.values.toList()
            override suspend fun assistantsNow(): List<Assistant> = assistantsById.values.toList()
            override suspend fun getById(id: String): Assistant? = assistantsById[id]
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
        nodeFiles = nodeFiles,
        workEnvFiles = workEnvFiles,
        plugins = plugins,
        userProfileAvatarDir = userProfileAvatarDir,
    )
}
