package com.mine.mio.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Wave2ModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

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

    @Test
    fun `deserializes project skill status camelCase wire payload and derives isTampered`() {
        val raw = """
            {
              "name": "deploy-check",
              "relPath": ".agents/skills/deploy-check/SKILL.md",
              "dirRelPath": ".agents/skills/deploy-check",
              "description": "Verify deploy",
              "trusted": false,
              "tampered": false,
              "sha256": "new-sha-256",
              "trustedSha256": "old-sha-256",
              "allowedTools": ["memory_read", "shell_exec"],
              "auxiliaryFiles": ["references/api.md"],
              "sizeBytes": 420,
              "contentPreview": "# Deploy",
              "contentTruncated": true
            }
        """.trimIndent()
        val parsed = json.decodeFromString(ProjectSkillStatus.serializer(), raw)
        assertEquals("deploy-check", parsed.name)
        assertEquals(".agents/skills/deploy-check/SKILL.md", parsed.relPath)
        assertEquals(".agents/skills/deploy-check", parsed.dirRelPath)
        assertEquals("Verify deploy", parsed.description)
        assertFalse(parsed.trusted)
        assertFalse(parsed.tampered)
        assertEquals("new-sha-256", parsed.sha256)
        assertEquals("old-sha-256", parsed.trustedSha256)
        assertEquals(listOf("memory_read", "shell_exec"), parsed.allowedTools)
        assertEquals(listOf("references/api.md"), parsed.auxiliaryFiles)
        assertEquals(420L, parsed.sizeBytes)
        assertEquals("# Deploy", parsed.contentPreview)
        assertTrue(parsed.contentTruncated)
        assertTrue(parsed.isTampered)

        val omittedRaw = """
            {
              "name": "fresh",
              "relPath": "skills/fresh/SKILL.md",
              "dirRelPath": "skills/fresh",
              "trusted": false,
              "tampered": false,
              "sha256": "sha-1"
            }
        """.trimIndent()
        val fresh = json.decodeFromString(ProjectSkillStatus.serializer(), omittedRaw)
        assertNull(fresh.trustedSha256)
        assertFalse(fresh.isTampered)
        assertTrue(fresh.copy(tampered = true).isTampered)
        assertFalse(fresh.copy(trusted = true, trustedSha256 = "other").isTampered)
        assertFalse(fresh.copy(trustedSha256 = "sha-1").isTampered)
    }
}
