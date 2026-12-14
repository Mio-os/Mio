package com.mine.mio.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Wave2ModelsTest {

    @Test
    fun `formats known and unknown sandbox backend labels`() {
        assertEquals("Windows AppContainer", formatSandboxBackendLabel("windows-appcontainer"))
        assertEquals("Windows 低权限令牌", formatSandboxBackendLabel("windows-low-il"))
        assertEquals("Linux Bubblewrap", formatSandboxBackendLabel("linux-bwrap"))
        assertEquals("Linux Landlock LSM", formatSandboxBackendLabel("linux-landlock"))
        assertEquals("macOS Seatbelt", formatSandboxBackendLabel("macos-seatbelt"))
        assertEquals("Android PRoot", formatSandboxBackendLabel("android-proot"))
        assertEquals("未检测到沙箱底座", formatSandboxBackendLabel(null))
        assertEquals("未检测到沙箱底座", formatSandboxBackendLabel("   "))
        assertEquals("custom-sandbox", formatSandboxBackendLabel(" custom-sandbox "))
    }

    @Test
    fun `detects tampered workspace hooks status`() {
        val freshUntrusted = WorkspaceHooksStatus(
            workspaceId = "w1",
            exists = true,
            trusted = false,
            sha256 = "aaa",
            trustedSha256 = null,
        )
        assertFalse(freshUntrusted.isTampered)

        val trusted = freshUntrusted.copy(trusted = true, trustedSha256 = "aaa")
        assertFalse(trusted.isTampered)

        val tampered = freshUntrusted.copy(trusted = false, sha256 = "bbb", trustedSha256 = "aaa")
        assertTrue(tampered.isTampered)
    }

    @Test
    fun `session config defaults match safe wave 1 baseline`() {
        val cfg = SessionConfig()
        assertEquals("off", cfg.sandboxMode)
        assertEquals("inherit", cfg.sandboxNetwork)
        assertFalse(cfg.autoCheckpoints)
    }
}
