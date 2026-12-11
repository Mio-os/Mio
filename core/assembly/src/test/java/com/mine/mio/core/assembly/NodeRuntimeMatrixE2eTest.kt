package com.mine.mio.core.assembly

import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.remote.BackendStatus
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.server.MioHttpServer
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerConfig
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

class NodeRuntimeMatrixE2eTest {

    @Test
    fun `desktop server node store encrypts tokens on disk and restores active selection`(@TempDir dir: File) = runBlocking {
        val store = DesktopServerNodeStore(dir)
        val phone = ServerNodeProfile(
            id = "phone-1",
            name = "My Android",
            baseUrl = "http://192.168.1.9:8765",
            token = "super-secret-android-token-abcdef",
        )
        store.upsert(phone)
        store.setActiveNodeId("phone-1")

        val rawJson = File(dir, "server_nodes.json").readText()
        assertFalse(rawJson.contains("super-secret-android-token-abcdef"))

        val reloaded = DesktopServerNodeStore(dir)
        assertEquals("phone-1", reloaded.activeNodeId.value)
        assertEquals(1, reloaded.nodes.value.size)
        assertEquals("super-secret-android-token-abcdef", reloaded.nodes.value.single().token)

        reloaded.delete("phone-1")
        assertTrue(reloaded.nodes.value.isEmpty())
        assertEquals(LOCAL_NODE_ID, reloaded.activeNodeId.value)
    }

    @Test
    fun `windows embedded single-process mode runs locally without HTTP server`(@TempDir dir: File) = runBlocking {
        val config = DesktopNodeConfig(
            platform = HostPlatform.WINDOWS,
            dataDir = dir,
            nodeName = "WinEmbedded",
            autoProvisionRuntime = false,
        )
        DesktopNodeRuntime.startEmbedded(config).use { runtime ->
            assertEquals(HostPlatform.WINDOWS, runtime.platform)
            assertEquals(NodeRuntimeMode.EMBEDDED, runtime.mode)
            assertEquals(BackendStatus.LOCAL, runtime.router.state.value.status)
            assertFalse(runtime.router.current.isRemote)

            val custom = Assistant(id = "embedded-win-a1", name = "Local Win Assistant", avatar = "")
            runtime.client.chat.assistants.upsert(custom)
            val all = runtime.client.chat.assistants.assistantsNow()
            assertTrue(all.any { it.id == "embedded-win-a1" })
        }
    }

    @Test
    fun `mutual peer mesh connects Windows server and Android server bidirectionally with zero data bleed`(@TempDir dir: File) = runBlocking {
        val winNode = startRealNodeServer(
            dataDir = File(dir, "win-server"),
            platform = HostPlatform.WINDOWS,
            osName = "Windows 11",
            nodeId = "node-win",
            nodeName = "Windows PC",
            token = "win-token-1234567890",
        )
        val androidNode = startRealNodeServer(
            dataDir = File(dir, "android-server"),
            platform = HostPlatform.ANDROID,
            osName = "Android 16",
            nodeId = "node-android",
            nodeName = "Phone Mio",
            token = "android-token-0987654321",
        )
        try {
            val winProfile = ServerNodeProfile(
                id = "peer-win",
                name = "Windows PC",
                baseUrl = "http://127.0.0.1:${winNode.port}",
                token = "win-token-1234567890",
            )
            val androidProfile = ServerNodeProfile(
                id = "peer-android",
                name = "Phone Mio",
                baseUrl = "http://127.0.0.1:${androidNode.port}",
                token = "android-token-0987654321",
            )

            // 1. Windows 客户端在 SERVER 模式下启动：默认回环连接本地 Windows Server（127.0.0.1）
            DesktopNodeRuntime.connectLoopbackServer(
                platform = HostPlatform.WINDOWS,
                clientDataDir = File(dir, "win-client"),
                loopbackProfile = winProfile,
            ).use { winClient ->
                val localInfo = winClient.router.state.value.remoteInfo!!
                assertEquals("windows", localInfo.platform)
                assertEquals("server", localInfo.runtimeMode)
                assertTrue(ServerCapabilities.DEVICE in localInfo.capabilities)
                assertTrue(ServerCapabilities.BROWSER in localInfo.capabilities)

                winClient.client.chat.assistants.upsert(Assistant(id = "win-only", name = "Win Assistant", avatar = ""))
                assertTrue(winClient.client.chat.assistants.assistantsNow().any { it.id == "win-only" })

                // 2. Windows 客户端切换至手机 Android Server 对等节点
                val switchedToPhone = winClient.router.switchToRemote(androidProfile).getOrThrow()
                assertEquals("android", switchedToPhone.remoteInfo?.platform)
                assertEquals("Android 16", switchedToPhone.remoteInfo?.osName)
                assertTrue(ServerCapabilities.MOBILE in switchedToPhone.remoteInfo!!.capabilities)
                assertFalse(winClient.client.chat.assistants.assistantsNow().any { it.id == "win-only" })

                winClient.client.chat.assistants.upsert(Assistant(id = "phone-only", name = "Phone Assistant", avatar = ""))
                assertTrue(winClient.client.chat.assistants.assistantsNow().any { it.id == "phone-only" })

                // 3. 切回本机：自动回到 127.0.0.1 Windows Server，数据完全隔离
                val backHome = winClient.router.switchToLocal().getOrThrow()
                assertEquals(LOCAL_NODE_ID, backHome.profile.id)
                assertEquals("windows", backHome.remoteInfo?.platform)
                val winAssistants = winClient.client.chat.assistants.assistantsNow()
                assertTrue(winAssistants.any { it.id == "win-only" })
                assertFalse(winAssistants.any { it.id == "phone-only" })
            }

            // 4. 反向互连：Android 客户端默认连自身 127.0.0.1 后，再切到 Windows Server 读取 Win 数据
            DesktopNodeRuntime.connectLoopbackServer(
                platform = HostPlatform.ANDROID,
                clientDataDir = File(dir, "android-client"),
                loopbackProfile = androidProfile,
            ).use { phoneClient ->
                assertTrue(phoneClient.client.chat.assistants.assistantsNow().any { it.id == "phone-only" })
                phoneClient.router.switchToRemote(winProfile).getOrThrow()
                val seenFromPhone = phoneClient.client.chat.assistants.assistantsNow()
                assertTrue(seenFromPhone.any { it.id == "win-only" })
                assertFalse(seenFromPhone.any { it.id == "phone-only" })
            }
        } finally {
            winNode.close()
            androidNode.close()
        }
    }

    @Test
    fun `default server capabilities follow orthogonal platform matrix`() {
        val androidCaps = defaultServerCapabilitiesFor(HostPlatform.ANDROID)
        val winCaps = defaultServerCapabilitiesFor(HostPlatform.WINDOWS)
        val linuxCaps = defaultServerCapabilitiesFor(HostPlatform.LINUX)

        assertTrue(ServerCapabilities.MOBILE in androidCaps)
        assertTrue(ServerCapabilities.DEVICE in androidCaps)
        assertTrue(ServerCapabilities.BROWSER in androidCaps)
        assertTrue(ServerCapabilities.WORKENV_PROOT in androidCaps)
        assertTrue(ServerCapabilities.LOCAL_AUDIO in androidCaps)
        assertTrue(ServerCapabilities.WEB_SEARCH in androidCaps)
        assertTrue(ServerCapabilities.VOICE in androidCaps)
        assertTrue(ServerCapabilities.CREATION in androidCaps)

        assertFalse(ServerCapabilities.MOBILE in winCaps)
        assertFalse(ServerCapabilities.WORKENV_PROOT in winCaps)
        assertTrue(ServerCapabilities.DEVICE in winCaps)
        assertTrue(ServerCapabilities.BROWSER in winCaps)
        assertTrue(ServerCapabilities.WEB_SEARCH in winCaps)
        assertTrue(ServerCapabilities.VOICE in winCaps)
        assertTrue(ServerCapabilities.CREATION in winCaps)

        assertFalse(ServerCapabilities.MOBILE in linuxCaps)
        assertFalse(ServerCapabilities.DEVICE in linuxCaps)
        assertFalse(ServerCapabilities.WORKENV_PROOT in linuxCaps)
        assertTrue(ServerCapabilities.BROWSER in linuxCaps)
        assertTrue(ServerCapabilities.STATS in linuxCaps)
    }

    private class RunningNodeServer(
        val port: Int,
        private val http: MioHttpServer,
        private val app: KoinApplication,
        private val dataStoreScope: CoroutineScope,
    ) : AutoCloseable {
        override fun close() {
            runCatching { http.stop() }
            runCatching { app.koin.get<MioCoreScopes>().shutdown() }
            runCatching { app.koin.get<MioDatabase>().close() }
            runCatching { app.koin.get<UsageDatabase>().close() }
            runCatching { app.koin.get<RuntimeLogDatabase>().close() }
            runCatching { app.koin.get<MemoryDatabase>().close() }
            runCatching { app.koin.get<KnowledgeDatabase>().close() }
            runCatching { runBlocking { dataStoreScope.coroutineContext.job.cancelAndJoin() } }
            runCatching { app.close() }
        }
    }

    private suspend fun startRealNodeServer(
        dataDir: File,
        platform: HostPlatform,
        osName: String,
        nodeId: String,
        nodeName: String,
        token: String,
    ): RunningNodeServer {
        val runtimePlatform = if (platform == HostPlatform.ANDROID) HostPlatform.LINUX else platform
        val cfg = DesktopNodeConfig(
            platform = runtimePlatform,
            dataDir = dataDir,
            nodeName = nodeName,
            autoProvisionRuntime = false,
        )
        val backupPaths = cfg.ensureDirectories()
        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val app = koinApplication { modules(mioDesktopNodeModules(cfg, backupPaths, dsScope)) }
        app.koin.get<HeadlessBootstrap>().run(waitForSeeding = true)
        val serverConfig = ServerConfig(
            host = "127.0.0.1",
            port = 0,
            token = token,
            nodeId = nodeId,
            nodeName = nodeName,
            osName = osName,
            platform = platform,
            capabilities = defaultServerCapabilitiesFor(platform),
        )
        val http = MioHttpServer(serverConfig, app.koin.get<MioServerServices>()).start(wait = false)
        return RunningNodeServer(http.actualPort(), http, app, dsScope)
    }
}
