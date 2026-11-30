package com.mine.mio.server

import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.mio.core.model.HostPlatform
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ServerBrowserPlatformDispatchTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `both windows and linux headless servers mount all 17 browser, webgrab, and google tools`() = runBlocking {
        val expectedBrowser = setOf(
            "browser_session", "browser_tabs", "browser_open", "browser_handoff",
            "browser_observe", "browser_read", "browser_screenshot", "browser_wait",
            "browser_act", "browser_touch", "browser_eval", "browser_cookies",
        )
        val expectedGoogle = setOf("google_search", "google_news", "google_images", "google_lens")

        for (platform in listOf(HostPlatform.WINDOWS, HostPlatform.LINUX)) {
            val server = HeadlessMioServer.start(
                ServerLaunchOptions(
                    dataDir = File(tempDir, "srv-${platform.wire}"),
                    port = 0,
                    platform = platform,
                    autoProvisionRuntime = false,
                ),
            )
            try {
                val all = server.koin.get<ToolCatalog>().all()
                val browserNames = all.filter { it.definition.group == BROWSER_TOOL_ID }.map { it.definition.name }.toSet()
                val webgrabNames = all.filter { it.definition.group == WEBGRAB_TOOL_ID }.map { it.definition.name }.toSet()
                val googleNames = all.filter { it.definition.group == GOOGLE_TOOL_ID }.map { it.definition.name }.toSet()

                assertEquals(expectedBrowser, browserNames, "platform=${platform.wire}")
                assertEquals(setOf("url_content"), webgrabNames, "platform=${platform.wire}")
                assertEquals(expectedGoogle, googleNames, "platform=${platform.wire}")
                assertTrue(all.any { it.definition.name == "google_lens" })
            } finally {
                server.close()
            }
        }
    }
}
