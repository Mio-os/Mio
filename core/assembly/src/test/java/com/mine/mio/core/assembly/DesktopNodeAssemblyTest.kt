package com.mine.mio.core.assembly

import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.server.MioServerServices
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.dsl.koinApplication

class DesktopNodeAssemblyTest {

    @Test
    fun `assembles Windows node with unified server services, plugin API and desktop tools`(@TempDir dir: File) {
        verifyDesktopNodeAssembly(dir = dir, platform = HostPlatform.WINDOWS, expectedDeviceTools = 18)
    }

    @Test
    fun `assembles Linux headless node with unified server services and zero device tools`(@TempDir dir: File) {
        verifyDesktopNodeAssembly(dir = dir, platform = HostPlatform.LINUX, expectedDeviceTools = 0)
    }

    private fun verifyDesktopNodeAssembly(
        dir: File,
        platform: HostPlatform,
        expectedDeviceTools: Int,
    ) {
        val config = DesktopNodeConfig(
            platform = platform,
            dataDir = dir,
            nodeName = "test-${platform.wire}",
            autoProvisionRuntime = false,
        )
        val backupPaths = config.ensureDirectories()
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val app = koinApplication {
            modules(mioDesktopNodeModules(config, backupPaths, dataStoreScope))
        }
        try {
            val koin = app.koin
            assertEquals(platform, koin.get<HostPlatform>())
            assertNotNull(koin.get<PluginHostApi>())
            val services = koin.get<MioServerServices>()
            val toolNames = services.existingToolNames?.invoke().orEmpty()
            assertTrue(toolNames.isNotEmpty())
            assertEquals(toolNames, koin.get<ToolCatalog>().all().map { it.definition.name }.toSet())

            val deviceToolCount = toolNames.count { it.startsWith("device_") }
            assertEquals(expectedDeviceTools, deviceToolCount)
            assertEquals(12, toolNames.count { it.startsWith("browser_") })
            assertTrue("url_content" in toolNames)
            assertTrue("google_search" in toolNames)
            assertTrue("google_lens" in toolNames)
        } finally {
            runCatching { app.koin.get<MioCoreScopes>().shutdown() }
            runCatching { app.koin.get<MioDatabase>().close() }
            runCatching { app.koin.get<UsageDatabase>().close() }
            runCatching { app.koin.get<VideoDatabase>().close() }
            runCatching { app.koin.get<FlowExecutionDatabase>().close() }
            runCatching { app.koin.get<MemoryDatabase>().close() }
            runCatching { app.koin.get<KnowledgeDatabase>().close() }
            runCatching { runBlocking { dataStoreScope.coroutineContext.job.cancelAndJoin() } }
            runCatching { app.close() }
        }
    }
}
