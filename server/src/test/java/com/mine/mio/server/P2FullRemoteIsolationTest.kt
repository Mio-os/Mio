package com.mine.mio.server

import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.task.ProviderConnectionResult
import com.mine.mio.core.domain.task.testConnection
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.remote.BackendHandle
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.SwitchableAttachmentRepository
import com.mine.mio.core.remote.SwitchableChatStreamRepository
import com.mine.mio.core.remote.SwitchableDataBackupRepository
import com.mine.mio.core.remote.SwitchableLinuxEnvRepository
import com.mine.mio.core.remote.SwitchableNetworkLogRepository
import com.mine.mio.core.remote.SwitchablePluginRuntimeStatusProvider
import com.mine.mio.core.remote.SwitchablePluginStore
import com.mine.mio.core.remote.SwitchableRemoteModelRepository
import com.mine.mio.core.remote.SwitchableSessionLogSource
import com.mine.mio.core.remote.SwitchableStorageCleanerRepository
import com.mine.mio.core.remote.SwitchableToolDescriptionRepository
import com.mine.mio.core.remote.SwitchableToolSettingsRepository
import com.mine.mio.core.remote.SwitchableWebSearchRepository
import com.mine.mio.core.remote.SwitchableWebSearchSettingsRepository
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import org.koin.core.Koin

/**
 * #129 P2 端到端全节点隔离回归测试：
 * 启动双真实 HeadlessMioServer（本机节点 + 远端节点）+ 回环模拟上游（OpenAI /models + /chat/completions + SearXNG），
 * 验证 P2.1 / P2.2 / P2.3 全部 14 项服务通过 Switchable* 切到远端后 100% 落在远端节点且绝不污染本机节点。
 */
class P2FullRemoteIsolationTest {

    @Test
    fun `p2 services execute strictly on remote node without touching local node`(@TempDir tempDir: File) = runBlocking {
        val localDir = File(tempDir, "local")
        val remoteDir = File(tempDir, "remote")
        val cacheDir = File(tempDir, "cache")

        val mockUpstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/models") { ex ->
                val body = """{"data":[{"id":"cloud-model-1"},{"id":"cloud-model-2"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/v1/models") { ex ->
                val body = """{"data":[{"id":"cloud-model-1"},{"id":"cloud-model-2"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/v1/chat/completions") { ex ->
                val sse = buildString {
                    append("data: {\"id\":\"t1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"pong\"}}]}\n\n")
                    append("data: [DONE]\n\n")
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
            createContext("/search") { ex ->
                val body = """{"results":[{"title":"Cloud Hit","url":"https://example.com","content":"from-remote"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }

        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(localDir, host = "127.0.0.1", port = 0, explicitToken = "local-tok", explicitName = "Local"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(remoteDir, host = "127.0.0.1", port = 0, explicitToken = "remote-tok", explicitName = "Remote"),
        )
        try {
            val router = BackendRouter(backendHandleFrom(localServer.koin, LOCAL_NODE_ID), InMemoryServerNodeStore(), cacheDir)
            val remotePort = remoteServer.actualPort()
            val profile = ServerNodeProfile(id = "r1", name = "Remote", baseUrl = "http://127.0.0.1:$remotePort", token = "remote-tok")
            assertTrue(router.switchToRemote(profile).isSuccess)

            // P2.1: RemoteModelRepository + ChatStreamRepository(testConnection) + LinuxEnvRepository
            val remoteModels = SwitchableRemoteModelRepository(router)
            val chatStream = SwitchableChatStreamRepository(router)
            val linuxEnv = SwitchableLinuxEnvRepository(router)
            val upstreamBase = "http://127.0.0.1:${mockUpstream.address.port}"
            val provider = Provider(
                id = "p1",
                name = "Mock",
                type = ProviderType.OpenAI,
                apiKey = "sk-test",
                baseUrl = upstreamBase,
                path = "/v1/chat/completions",
            )
            val listed = remoteModels.listModels(provider, forceRefresh = true)
            assertTrue(listed.any { it.wireId == "cloud-model-1" }, "Expected cloud-model-1 in $listed")
            val testConn = chatStream.testConnection(
                provider,
                listOf(ModelInfo(id = "m1", wireId = "cloud-model-1", name = "Cloud 1", providerId = "p1", type = ModelType.CHAT)),
                "m1",
            )
            assertTrue(testConn is ProviderConnectionResult.Connected, "Expected Connected, got $testConn")
            assertNotNull(linuxEnv.status.first())

            // P2.2: DataBackupRepository (estimate + encrypted export + peek + inspect) + StorageCleaner + Attachment
            val backup = SwitchableDataBackupRepository(router)
            val estimate = backup.estimate()
            assertTrue(estimate.totalBytes > 0L, "Expected non-empty remote backup estimate")
            val exportedBytes = ByteArrayOutputStream()
            val exportRes = backup.exportTo(exportedBytes, passphrase = "secret-pass") {}
            assertTrue(exportRes is DataBackupResult.Exported && exportRes.bytes > 0L, "Expected exported bytes, got $exportRes")
            val rawArchive = exportedBytes.toByteArray()
            val peek = backup.peek(ByteArrayInputStream(rawArchive))
            assertTrue(peek.encrypted)
            val inspection = backup.inspect(ByteArrayInputStream(rawArchive), passphrase = "secret-pass")
            assertEquals("Remote", inspection.manifest.device)
            assertTrue(inspection.manifest.filesDir.contains("remote"), "Backup manifest must come from remote node")

            val cleaner = SwitchableStorageCleanerRepository(router)
            val scan = cleaner.scanOrphans()
            assertNotNull(scan)
            val cleanRes = cleaner.cleanOrphans(setOf(OrphanCategory.TEMP_DOWNLOADS))
            assertEquals(0, cleanRes.deletedItems)

            val attachments = SwitchableAttachmentRepository(router)
            assertEquals(0, attachments.sweepOrphans())

            // P2.3: ToolSettings + ToolDescription + WebSearchSettings + WebSearch + NetworkLog + SessionLog + PluginStore
            val toolSettings = SwitchableToolSettingsRepository(router)
            val toolDescriptions = SwitchableToolDescriptionRepository(router)
            val webSearchSettings = SwitchableWebSearchSettingsRepository(router)
            val webSearch = SwitchableWebSearchRepository(router)
            val networkLogs = SwitchableNetworkLogRepository(router)
            val sessionLogs = SwitchableSessionLogSource(router)
            val plugins = SwitchablePluginStore(router)
            val pluginStatus = SwitchablePluginRuntimeStatusProvider(router)

            toolSettings.setVercelGatewayApiKey("vk-remote-only")
            toolSettings.setHanimeCookie("cookie-remote")
            toolSettings.setMcpLongTask("mcp-1", true)
            toolDescriptions.setOverride("web_grab", "remote override")
            assertEquals("vk-remote-only", toolSettings.vercelGatewayApiKey.first { it == "vk-remote-only" })
            assertEquals("cookie-remote", toolSettings.hanimeCookie.first { it == "cookie-remote" })
            assertTrue("mcp-1" in toolSettings.mcpLongTaskServerIds.first { "mcp-1" in it })
            assertEquals("remote override", toolDescriptions.overrides.first { it["web_grab"] == "remote override" }["web_grab"])

            val wsService = WebSearchService(
                id = "ws-remote",
                toolName = "remote_search",
                displayName = "Remote SearXNG",
                connection = WebSearchConnection(engine = WebSearchEngine.SEARXNG, instanceUrl = upstreamBase),
            )
            webSearchSettings.save(wsService, creating = true)
            assertTrue(webSearchSettings.settings.first { s -> s.services.any { it.id == "ws-remote" } }.services.any { it.id == "ws-remote" })
            val searchResult = webSearch.search(wsService.connection, "hello", 5)
            assertEquals("Cloud Hit", searchResult.results.firstOrNull()?.title)

            // 远端刚打过 /v1/models / /v1/chat/completions / /search，远端抓包日志应有记录且可清
            assertTrue(networkLogs.entries.first().isNotEmpty(), "Expected remote network log entries")
            networkLogs.clear()
            assertEquals(emptyList(), sessionLogs.read("non-existent-session"))

            // 插件全链路：上传 zip 暂存 -> 授权安装 -> 写配置 -> 拉 UI 资源 -> 启停 -> 卸载
            val zipBytes = buildSamplePluginZip()
            val staged = plugins.stageFromZip(zipBytes)
            assertEquals("demo_remote_plugin", staged.manifest.id)
            plugins.installFrom(staged.stagingDir, existingToolNames = emptySet(), removeSource = true)
            assertTrue(plugins.plugins.first { list -> list.any { it.manifest.id == "demo_remote_plugin" } }.any { it.manifest.id == "demo_remote_plugin" })
            plugins.setConfigValue("demo_remote_plugin", "greeting", "hi-cloud")
            assertEquals("hi-cloud", plugins.configValues("demo_remote_plugin")["greeting"])
            val uiAsset = plugins.resolveUiAsset("demo_remote_plugin", "ui/index.html")
            assertNotNull(uiAsset)
            assertTrue(uiAsset.readText().contains("Remote Plugin UI"))
            plugins.setEnabled("demo_remote_plugin", false)
            assertFalse(plugins.plugins.first { list -> list.firstOrNull { it.manifest.id == "demo_remote_plugin" }?.enabled == false }
                .first { it.manifest.id == "demo_remote_plugin" }.enabled)
            assertNotNull(pluginStatus.statuses.value)
            plugins.uninstall("demo_remote_plugin")
            assertTrue(plugins.plugins.first { list -> list.none { it.manifest.id == "demo_remote_plugin" } }.isEmpty())

            // 切回本机：验证本机零污染
            assertTrue(router.switchToLocal().isSuccess)
            assertEquals("", toolSettings.vercelGatewayApiKey.first())
            assertTrue(webSearchSettings.settings.first().services.none { it.id == "ws-remote" })
            assertTrue(plugins.plugins.first().none { it.manifest.id == "demo_remote_plugin" })
        } finally {
            localServer.close()
            remoteServer.close()
            mockUpstream.stop(0)
        }
    }

    private fun buildSamplePluginZip(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                """
                {
                  "id": "demo_remote_plugin",
                  "name": "Demo Remote Plugin",
                  "version": "1.0.0",
                  "description": "P2 isolation test plugin",
                  "permissions": [],
                  "settings": [{"key": "greeting", "label": "Greeting", "type": "text"}],
                  "ui": {"title": "Demo UI", "entry": "ui/index.html"}
                }
                """.trimIndent().toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("main.js"))
            zip.write("function ping() { return { ok: true }; }\n".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ui/index.html"))
            zip.write("<html><body><h1>Remote Plugin UI</h1></body></html>".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun backendHandleFrom(koin: Koin, nodeId: String) = BackendHandle(
        nodeId = nodeId,
        isRemote = false,
        providers = koin.get(),
        models = koin.get(),
        assistants = koin.get(),
        sessions = koin.get(),
        messages = koin.get(),
        config = koin.get(),
        selection = koin.get(),
        sessionFork = koin.get(),
        sessionSend = koin.get(),
        sessionLifecycle = koin.get(),
        agentCommands = koin.get(),
        agentQueries = koin.get(),
        agentInteractions = koin.get(),
        agentPresentation = koin.get(),
        timelineUpdates = koin.get(),
        sessionPermissions = koin.get(),
        todos = koin.get(),
        workEnvs = koin.get(),
        workEnvFiles = koin.get(),
        knowledgeBases = koin.get(),
        knowledgeIndex = koin.get(),
        memory = koin.get(),
        presets = koin.get(),
        worldBooks = koin.get(),
        regexes = koin.get(),
        regexGroups = koin.get(),
        skills = koin.get(),
        mcpServers = koin.get(),
        flows = koin.get(),
        flowExecutions = koin.get(),
        automations = koin.get(),
        manualAutomation = koin.get(),
        automationResultNotices = koin.get(),
        media = koin.get(),
        usageStats = koin.get(),
        storageStats = koin.get(),
        remoteModels = koin.get(),
        chatStream = koin.get(),
        linuxEnv = koin.get(),
        dataBackup = koin.get(),
        storageCleaner = koin.get(),
        attachments = koin.get(),
        nodeFiles = koin.get(),
        toolSettings = koin.get(),
        toolDescriptions = koin.get(),
        webSearchSettings = koin.get(),
        webSearch = koin.get(),
        networkLogs = koin.get(),
        sessionLogs = koin.get(),
        plugins = koin.get(),
        pluginRuntimeStatus = koin.get(),
        voiceProfiles = koin.get(),
        asr = koin.get(),
        tts = koin.get(),
        geminiVoices = koin.get(),
        advancedImageProfiles = koin.get(),
        videoProfiles = koin.get(),
        imageGeneration = koin.get(),
        advancedImageGeneration = koin.get(),
        comfyDefinitions = koin.get(),
        comfyProfileTest = koin.get(),
        comfyImageJobs = koin.get(),
        videoGeneration = koin.get(),
    )
}
