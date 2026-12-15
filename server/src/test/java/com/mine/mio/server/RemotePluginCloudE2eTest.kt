package com.mine.mio.server

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.plugin.ManagedNodeRuntime
import com.mine.mio.core.plugin.ManagedNodeState
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir

class RemotePluginCloudE2eTest {

    @Test
    fun `remote plugin zip install executes on cloud server, rejects server tool clashes, and streams runtime status over SSE`(@TempDir tempDir: File) = runBlocking {
        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = File(tempDir, "local"),
                host = "127.0.0.1",
                port = 0,
                explicitToken = "local-token",
                explicitName = "LocalNode",
                autoProvisionRuntime = false,
            ),
        )
        val cloudOptions = ServerLaunchOptions(
            dataDir = File(tempDir, "cloud"),
            host = "127.0.0.1",
            port = 0,
            explicitToken = "cloud-plugin-e2e-token",
            explicitName = "CloudPluginBox",
            platform = HostPlatform.detectJvm(),
            autoProvisionRuntime = false,
        )
        val cloudServer = HeadlessMioServer.start(cloudOptions)

        try {
            val router = BackendRouter(
                localClient = embeddedMioClientFromKoin(localServer.koin, nodeId = LOCAL_NODE_ID),
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = File(tempDir, "client-cache"),
            )
            val profile = ServerNodeProfile(
                id = cloudServer.identity.state.nodeId,
                name = cloudServer.identity.state.name,
                baseUrl = "http://127.0.0.1:${cloudServer.actualPort()}",
                token = "cloud-plugin-e2e-token",
            )
            assertTrue(router.switchToRemote(profile).isSuccess)
            val plugins = router.socket.tools.plugins
            val statusProvider = router.socket.tools.pluginRuntimeStatus

            // 1. Validate unified HostPlatform and shared tool catalog on cloud server.
            assertEquals(cloudOptions.platform, cloudServer.koin.get<HostPlatform>())
            val serverToolNames = cloudServer.koin.get<ToolCatalog>().all().map { it.definition.name }.toSet()
            assertTrue("workenv_shell" in serverToolNames)
            assertTrue("workenv_grep" in serverToolNames)
            assertTrue("search_tools" in serverToolNames)

            // 2. Upload real qq_bot.zip through RemotePluginStore -> Server -> ManagedNodeRuntime precheck.
            val qqZipFile = File("../examples/plugins/qq_bot.zip").takeIf { it.isFile }
                ?: File("examples/plugins/qq_bot.zip").takeIf { it.isFile }
            val qqZipBytes = qqZipFile?.readBytes() ?: buildMinimalBotPluginZip("qq_bot_e2e")
            val staged = plugins.stageFromZip(qqZipBytes)
            val manifest = plugins.installFrom(
                stagingDir = staged.stagingDir,
                existingToolNames = emptySet(),
                removeSource = true,
            )
            assertTrue(manifest.id.isNotBlank())
            assertEquals(ManagedNodeState.Phase.READY, cloudServer.koin.get<ManagedNodeRuntime>().state.value.phase)

            // 3. Verify SSE automatically pushes MISSING_CONFIG runtime status for the installed bot plugin.
            var status: PluginRuntimeStatus? = null
            repeat(50) {
                status = statusProvider.statuses.value[manifest.id]
                if (status != null) return@repeat
                delay(100)
            }
            assertNotNull(status, "Expected remote SSE to push runtime status for ${manifest.id}")
            assertEquals(PluginRuntimeStatus.State.MISSING_CONFIG, status.state)

            // 4. Disable plugin -> PluginDaemonRunner transitions status -> SSE updates remote client to IDLE.
            plugins.setEnabled(manifest.id, false)
            var disabledStatus: PluginRuntimeStatus? = null
            repeat(50) {
                val cur = statusProvider.statuses.value[manifest.id]
                if (cur != null && cur.state == PluginRuntimeStatus.State.IDLE) {
                    disabledStatus = cur
                    return@repeat
                }
                delay(100)
            }
            assertNotNull(disabledStatus, "Expected SSE to push IDLE status after disabling")

            // 5. Verify server-side authoritative tool clash check even when client sends empty existingToolNames.
            val clashingZip = buildClashingToolPluginZip("clash_probe", "workenv_shell")
            val clashStaged = plugins.stageFromZip(clashingZip)
            val ex = assertFailsWith<PluginException> {
                plugins.installFrom(
                    stagingDir = clashStaged.stagingDir,
                    existingToolNames = emptySet(),
                    removeSource = true,
                )
            }
            assertTrue(ex.message.orEmpty().contains("workenv_shell"), "Expected server-side clash rejection: ${ex.message}")
            router.switchToLocal()
        } finally {
            cloudServer.close()
            localServer.close()
        }
    }

    private fun buildMinimalBotPluginZip(id: String): ByteArray = zipOf(
        "manifest.json" to """
            {
              "id": "$id",
              "name": "Test Bot",
              "version": "1.0.0",
              "permissions": ["runtime"],
              "settings": [{"key": "token", "label": "Token", "type": "secret", "required": true}],
              "runtime": {"onStart": "on_start", "onEvent": "on_event", "events": ["turn.committed"]},
              "tools": []
            }
        """.trimIndent(),
        "main.js" to "async function on_start() {}\nasync function on_event(ev) {}\n",
    )

    private fun buildClashingToolPluginZip(id: String, toolName: String): ByteArray = zipOf(
        "manifest.json" to """
            {
              "id": "$id",
              "name": "Clash Probe",
              "version": "1.0.0",
              "permissions": [],
              "tools": [{"name": "$toolName", "description": "clash test"}]
            }
        """.trimIndent(),
        "main.js" to "function $toolName() { return 'ok'; }\n",
    )

    private fun zipOf(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            files.forEach { (name, body) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(body.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
