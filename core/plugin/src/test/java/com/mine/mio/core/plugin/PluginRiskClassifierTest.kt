package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith

// 对齐 Rust `mio-plugin/src/manifest.rs::classify_risk` 的正反例门禁单测：
// 确保 JVM 侧永不比 Rust 侧宽松（未申报 agent.hooks 的钩子、通用宿主高敏别名与 STDIO MCP 均须触发高敏二次确认）。
class PluginRiskClassifierTest {

    @TempDir
    lateinit var root: File

    private fun baseManifest() = PluginManifest(
        id = "risk_probe",
        name = "Risk Probe",
        version = "1.0.0",
    )

    @Test
    fun `声明 hooks 但未声明 agent_hooks 必须触发三级高敏二次确认且被安装门拦截`() {
        val manifest = baseManifest().copy(
            hooks = listOf(PluginHookSpec(event = "turn.before", handler = "on_turn")),
        )
        val risk = PluginRiskClassifier.classify(manifest)
        assertEquals(PluginPermissionTier.HIGH_RISK, risk.tier)
        assertTrue(risk.requiresSecondConfirm)
        assertTrue(risk.highRiskReasons.any { it.contains("agent.hooks") })

        // 反例：confirmHighRisk=false 必须拦截
        assertFailsWith<PluginException> {
            PluginManager.enforceHighRiskGate(manifest, confirmHighRisk = false)
        }
        // 正例：confirmHighRisk=true 放行
        val confirmed = PluginManager.enforceHighRiskGate(manifest, confirmHighRisk = true)
        assertTrue(confirmed.requiresSecondConfirm)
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

        assertFailsWith<PluginException> {
            PluginManager.enforceHighRiskGate(manifest, confirmHighRisk = false)
        }
        PluginManager.enforceHighRiskGate(manifest, confirmHighRisk = true)
    }

    @Test
    fun `Agent Plugins 1_0_0 包内 STDIO MCP 未二次确认必被 PluginManager 拒装`() = runBlocking {
        val dir = File(root, "staging/stdio-pkg").apply { mkdirs() }
        File(dir, "plugin.json").writeText(
            """{"${'$'}schema":"https://agent-plugins.org/schemas/1.0.0/plugin.json","name":"local_cli","version":"1.0.0"}""",
        )
        File(dir, "mcp.json").writeText(
            """{"mcpServers":{"cli":{"transport":"stdio","command":"npx","args":["-y","demo"]}}}""",
        )

        val manager = PluginManager(File(root, "plugins"))
        // 反例：默认 confirmHighRisk=false 必须拦截
        val ex = assertFailsWith<PluginException> {
            manager.installFrom(dir, existingToolNames = emptySet(), removeSource = false)
        }
        assertTrue(ex.message.orEmpty().contains("STDIO"), "unexpected err: ${ex.message}")

        // 正例：显式 confirmHighRisk=true 允许安装
        val installed = manager.installFrom(
            dir,
            existingToolNames = emptySet(),
            removeSource = false,
            confirmHighRisk = true,
        )
        assertEquals("local_cli", installed.id)
    }

    @Test
    fun `常规与二级隐私插件不触发高敏二次确认`() {
        val routine = baseManifest().copy(permissions = listOf("http", "runtime"))
        val routineRisk = PluginRiskClassifier.classify(routine)
        assertEquals(PluginPermissionTier.STANDARD, routineRisk.tier)
        assertFalse(routineRisk.requiresSecondConfirm)
        assertTrue(routineRisk.highRiskReasons.isEmpty())
        assertTrue(routineRisk.warnings.isEmpty())
        PluginManager.enforceHighRiskGate(routine, confirmHighRisk = false)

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
        PluginManager.enforceHighRiskGate(privacy, confirmHighRisk = false)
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
