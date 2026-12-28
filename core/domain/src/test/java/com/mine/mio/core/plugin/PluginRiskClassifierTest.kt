package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 对齐 Rust `mio-plugin/src/manifest.rs::classify_risk` 的正反例门禁单测：
// 确保客户端风险投影永不比 Rust 侧宽松（未申报 agent.hooks 的钩子、通用宿主高敏别名与 STDIO MCP 均须触发高敏二次确认）。
class PluginRiskClassifierTest {

    private fun baseManifest() = PluginManifest(
        id = "risk_probe",
        name = "Risk Probe",
        version = "1.0.0",
    )

    @Test
    fun `声明 hooks 但未声明 agent_hooks 必须触发三级高敏二次确认`() {
        val manifest = baseManifest().copy(
            hooks = listOf(PluginHookSpec(event = "turn.before", handler = "on_turn")),
        )
        val risk = PluginRiskClassifier.classify(manifest)
        assertEquals(PluginPermissionTier.HIGH_RISK, risk.tier)
        assertTrue(risk.requiresSecondConfirm)
        assertTrue(risk.highRiskReasons.any { it.contains("agent.hooks") })
    }

    @Test
    fun `通用宿主高敏别名与大小写作用域均触发三级高敏二次确认`() {
        val manifest = baseManifest().copy(
            permissions = listOf("shell", "FS.WRITE:/workspace", "Providers.Read"),
        )
        val risk = PluginRiskClassifier.classify(manifest)
        assertEquals(PluginPermissionTier.HIGH_RISK, risk.tier)
        assertTrue(risk.requiresSecondConfirm)
        assertEquals(3, risk.highRiskReasons.size)
    }

    @Test
    fun `声明 STDIO MCP 必须触发三级高敏二次确认`() {
        val manifest = baseManifest().copy(
            mcpServers = listOf(
                McpServer(
                    id = "cli",
                    name = "CLI",
                    transport = McpTransport.STDIO,
                    command = "npx",
                    args = listOf("-y", "demo"),
                ),
            ),
        )
        val risk = PluginRiskClassifier.classify(manifest)
        assertEquals(PluginPermissionTier.HIGH_RISK, risk.tier)
        assertTrue(risk.requiresSecondConfirm)
        assertTrue(risk.highRiskReasons.any { it.contains("STDIO") })
    }

    @Test
    fun `常规与二级隐私插件不触发高敏二次确认`() {
        val routine = baseManifest().copy(permissions = listOf("http", "runtime"))
        val routineRisk = PluginRiskClassifier.classify(routine)
        assertEquals(PluginPermissionTier.STANDARD, routineRisk.tier)
        assertFalse(routineRisk.requiresSecondConfirm)
        assertTrue(routineRisk.highRiskReasons.isEmpty())
        assertTrue(routineRisk.warnings.isEmpty())

        val privacy = baseManifest().copy(
            permissions = listOf("sessions.read", "fs.read:/docs"),
            mcpServers = listOf(
                McpServer(id = "h1", name = "Docs", transport = McpTransport.HTTP, url = "https://docs.example.com/mcp"),
            ),
        )
        val privacyRisk = PluginRiskClassifier.classify(privacy)
        assertEquals(PluginPermissionTier.PRIVACY, privacyRisk.tier)
        assertFalse(privacyRisk.requiresSecondConfirm)
        assertTrue(privacyRisk.highRiskReasons.isEmpty())
        assertEquals(3, privacyRisk.warnings.size)
    }

    @Test
    fun `mergeWithRemote 只升不降保留后端高敏告警`() {
        val localSafe = PluginRiskClassifier.classify(baseManifest().copy(permissions = listOf("http")))
        val merged = PluginRiskClassifier.mergeWithRemote(
            local = localSafe,
            remoteTierWire = "TIER3_HIGH_RISK",
            remoteRequiresSecondConfirm = true,
            remoteWarnings = listOf("后端新增高敏策略拦截：需要二次确认"),
        )
        assertEquals(PluginPermissionTier.HIGH_RISK, merged.tier)
        assertTrue(merged.requiresSecondConfirm)
        assertEquals(listOf("后端新增高敏策略拦截：需要二次确认"), merged.highRiskReasons)
    }
}
