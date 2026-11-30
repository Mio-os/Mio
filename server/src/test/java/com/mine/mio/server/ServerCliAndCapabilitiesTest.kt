package com.mine.mio.server

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.remote.RemoteHttpClient
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ServerCliAndCapabilitiesTest {

    @Test
    fun `parses expose-lan flag and MIO_HOST MIO_PORT MIO_NODE_NAME env vars`() {
        val fromEnv = ServerCli.parse(
            args = emptyArray(),
            env = mapOf(
                "MIO_HOST" to "0.0.0.0",
                "MIO_PORT" to "9123",
                "MIO_NODE_NAME" to "LabBox",
                "MIO_PLATFORM" to "linux",
            ),
        )
        assertEquals("0.0.0.0", fromEnv.host)
        assertEquals(9123, fromEnv.port)
        assertEquals("LabBox", fromEnv.explicitName)
        assertEquals(HostPlatform.LINUX, fromEnv.platform)

        val exposeLan = ServerCli.parse(args = arrayOf("--expose-lan", "--port", "9444"), env = emptyMap())
        assertEquals("0.0.0.0", exposeLan.host)
        assertEquals(9444, exposeLan.port)
    }

    @Test
    fun `exposes orthogonal platform metadata and capabilities via info endpoint`(@TempDir dir: File) = runBlocking {
        HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = File(dir, "win"),
                host = "127.0.0.1",
                port = 0,
                explicitToken = "tok-win-info",
                platform = HostPlatform.WINDOWS,
                autoProvisionRuntime = false,
            ),
        ).use { server ->
            val port = server.actualPort()
            val info = RemoteHttpClient(
                ServerNodeProfile("win", "Win", "http://127.0.0.1:$port", "tok-win-info"),
            ).probeInfo()
            assertEquals("windows", info.platform)
            assertEquals("server", info.runtimeMode)
            assertTrue(ServerCapabilities.DEVICE in info.capabilities)
            assertTrue(ServerCapabilities.BROWSER in info.capabilities)
        }

        HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = File(dir, "linux"),
                host = "127.0.0.1",
                port = 0,
                explicitToken = "tok-linux-info",
                platform = HostPlatform.LINUX,
                autoProvisionRuntime = false,
            ),
        ).use { server ->
            val port = server.actualPort()
            val info = RemoteHttpClient(
                ServerNodeProfile("linux", "Linux", "http://127.0.0.1:$port", "tok-linux-info"),
            ).probeInfo()
            assertEquals("linux", info.platform)
            assertEquals("server", info.runtimeMode)
            assertFalse(ServerCapabilities.DEVICE in info.capabilities)
            assertTrue(ServerCapabilities.BROWSER in info.capabilities)
        }
    }
}
