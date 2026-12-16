package com.mine.mio.feature.tools

import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.plugin.PluginHookSpec
import com.mine.mio.core.plugin.PluginManifest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
