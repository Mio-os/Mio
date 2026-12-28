package com.mine.mio.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HostPlatformTest {

    @Test
    fun `parses platform aliases case-insensitively`() {
        assertEquals(HostPlatform.ANDROID, HostPlatform.parse("Android"))
        assertEquals(HostPlatform.WINDOWS, HostPlatform.parse("win64"))
        assertEquals(HostPlatform.WINDOWS, HostPlatform.parse(" WINDOWS "))
        assertEquals(HostPlatform.LINUX, HostPlatform.parse("linux"))
        assertNull(HostPlatform.parse("unknown"))
        assertNull(HostPlatform.parse(null))
    }

    @Test
    fun `detects platform from JVM properties`() {
        assertEquals(HostPlatform.ANDROID, HostPlatform.detectJvm(osName = "Linux", vmName = "Dalvik"))
        assertEquals(HostPlatform.WINDOWS, HostPlatform.detectJvm(osName = "Windows 11", vmName = "OpenJDK 64-Bit Server VM"))
        assertEquals(HostPlatform.LINUX, HostPlatform.detectJvm(osName = "Linux", vmName = "OpenJDK 64-Bit Server VM"))
        assertTrue(HostPlatform.LINUX.isDesktopOrServer)
        assertTrue(HostPlatform.WINDOWS.isDesktopOrServer)
        assertFalse(HostPlatform.ANDROID.isDesktopOrServer)
    }

    @Test
    fun `resolves orthogonal default runtime mode per platform and parses aliases`() {
        assertEquals(NodeRuntimeMode.EMBEDDED, HostPlatform.ANDROID.defaultRuntimeMode)
        assertEquals(NodeRuntimeMode.SERVER, HostPlatform.WINDOWS.defaultRuntimeMode)
        assertEquals(NodeRuntimeMode.SERVER, HostPlatform.LINUX.defaultRuntimeMode)

        assertTrue(NodeRuntimeMode.EMBEDDED.isEmbedded)
        assertFalse(NodeRuntimeMode.EMBEDDED.isServer)
        assertTrue(NodeRuntimeMode.SERVER.isServer)
        assertFalse(NodeRuntimeMode.SERVER.isEmbedded)

        assertEquals(NodeRuntimeMode.EMBEDDED, NodeRuntimeMode.parse("embedded"))
        assertEquals(NodeRuntimeMode.EMBEDDED, NodeRuntimeMode.parse("LOCAL"))
        assertEquals(NodeRuntimeMode.EMBEDDED, NodeRuntimeMode.parse("single"))
        assertEquals(NodeRuntimeMode.SERVER, NodeRuntimeMode.parse("server"))
        assertEquals(NodeRuntimeMode.SERVER, NodeRuntimeMode.parse("daemon"))
        assertEquals(NodeRuntimeMode.SERVER, NodeRuntimeMode.parse("dual"))
        assertEquals(NodeRuntimeMode.SERVER, NodeRuntimeMode.parse("headless"))
        assertNull(NodeRuntimeMode.parse("invalid"))
        assertNull(NodeRuntimeMode.parse(null))
    }
}
