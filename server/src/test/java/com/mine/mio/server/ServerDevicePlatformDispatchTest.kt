package com.mine.mio.server

import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.HostPlatform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir

class ServerDevicePlatformDispatchTest {

    @Test
    fun `Windows server registers 18 device tools while Linux server routes to headless with zero device tools`(@TempDir tempDir: File) = runBlocking {
        val winServer = HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = File(tempDir, "win"),
                host = "127.0.0.1",
                port = 0,
                explicitToken = "win-tok",
                explicitName = "WinDesktopNode",
                platform = HostPlatform.WINDOWS,
                autoProvisionRuntime = false,
            ),
        )
        val linuxServer = HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = File(tempDir, "linux"),
                host = "127.0.0.1",
                port = 0,
                explicitToken = "linux-tok",
                explicitName = "LinuxCloudNode",
                platform = HostPlatform.LINUX,
                autoProvisionRuntime = false,
            ),
        )

        try {
            val winDeviceTools = winServer.koin.get<ToolCatalog>().all()
                .filter { it.definition.group == DEVICE_TOOL_ID }
            val winNames = winDeviceTools.map { it.definition.name }.toSet()
            assertEquals(18, winDeviceTools.size)
            assertTrue("device_screenshot" in winNames)
            assertTrue("device_dump_ui" in winNames)
            assertTrue("device_tap" in winNames)
            assertTrue("device_clipboard_get" in winNames)
            assertFalse("device_adb_shell" in winNames)

            val linuxDeviceTools = linuxServer.koin.get<ToolCatalog>().all()
                .filter { it.definition.group == DEVICE_TOOL_ID }
            assertTrue(linuxDeviceTools.isEmpty(), "Headless Linux server must not mount GUI device tools: $linuxDeviceTools")
        } finally {
            winServer.close()
            linuxServer.close()
        }
    }
}
