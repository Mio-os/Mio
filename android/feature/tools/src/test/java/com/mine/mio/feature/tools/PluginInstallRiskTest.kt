package com.mine.mio.feature.tools

import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.plugin.PluginHookSpec
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRiskReport
import com.mine.mio.core.plugin.StagedPlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginInstallRiskTest {

    private fun baseManifest() = PluginManifest(
        id = "test_plugin",
        name = "Test Plugin",
        version = "1.0.0",
    )

    @Test
    fun stdioMcpServerTriggersHighRiskSecondaryConfirmEvenWithoutPermissions() {
        val manifest = baseManifest().copy(
            mcpServers = listOf(
                McpServer(id = "s1", name = "Local CLI", transport = McpTransport.STDIO, command = "npx"),
            ),
        )
        val reasons = collectHighRiskReasons(manifest)
        assertTrue("STDIO MCP 必须触发三级二次确认", reasons.any { it.contains("STDIO") })
    }

    @Test
    fun undeclaredHooksAndRustAliasTriggerHighRiskWhileHttpMcpDoesNot() {
        val hookManifest = baseManifest().copy(
            hooks = listOf(PluginHookSpec(event = "turn/before", handler = "onBefore")),
        )
        assertTrue(collectHighRiskReasons(hookManifest).isNotEmpty())

        val aliasManifest = baseManifest().copy(permissions = listOf("shell"))
        assertTrue(collectHighRiskReasons(aliasManifest).isNotEmpty())

        val httpOnlyManifest = baseManifest().copy(
            mcpServers = listOf(
                McpServer(id = "h1", name = "Remote HTTP", transport = McpTransport.HTTP, url = "https://a.test"),
            ),
        )
        assertFalse(collectHighRiskReasons(httpOnlyManifest).isNotEmpty())
    }

    @Test
    fun dialogRendersAuthoritativeBackendRiskReasonsFromStagedPlugin() {
        val backendOnlyRisk = PluginRiskReport(
            tier = PluginPermissionTier.HIGH_RISK,
            requiresSecondConfirm = true,
            highRiskReasons = emptyList(),
            warnings = listOf("远端节点高敏策略：触发二次确认"),
        )
        val staged = StagedPlugin(
            manifest = baseManifest(),
            stagingDir = File("."),
            risk = backendOnlyRisk,
        )
        assertEquals(listOf("远端节点高敏策略：触发二次确认"), resolveHighRiskReasons(staged))
    }
}
