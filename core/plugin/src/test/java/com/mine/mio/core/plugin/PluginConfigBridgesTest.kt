package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginBackgroundJobDto
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginGlobalConfigDto
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMcpServerDto
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginModelWriteDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginProviderDto
import com.mine.mio.core.domain.tool.PluginSelectionDto
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginStorageStatsDto
import com.mine.mio.core.domain.tool.PluginThemeDto
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginUsageStatsDto
import com.mine.mio.core.domain.tool.PluginUserProfileDto
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// Batch C（settings / stats / providers / mcp）权限分级、按权隔离与明文凭据交付单测。
class PluginConfigBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `providers 与 mcp 属第三级高敏权限且按权诚实交付明文字段`() = runBlocking {
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.PROVIDERS_READ.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.MCP_READ.tier)
        assertEquals(PluginPermissionTier.PRIVACY, PluginPermission.STATS_READ.tier)
        val manager = PluginManager(tempDir("batch-c"), hostApiProvider = { FakeHost() }, jsEngine = NodeTestJsEngine())

        val s1 = tempDir("batch-c-ro")
        File(s1, "manifest.json").writeText(
            """{"id":"ro_c","name":"统计","version":"1.0.0","permissions":["stats.read"],"tools":[{"name":"probe_c","description":"探测"}]}""",
        )
        File(s1, "main.js").writeText(
            """async function probe_c() { return JSON.stringify({ u: (await mio.stats.usage()).totalTokens, pr: typeof mio.providers, mc: typeof mio.mcp, st: typeof mio.settings }); }""",
        )
        manager.installFrom(s1, emptySet(), confirmHighRisk = true)
        val t1 = manager.pluginTools().first { it.definition.name == "probe_c" }
        val r1 = t1.invoke(JsonObject(emptyMap()), ToolCallContext(t1, "probe_c", JsonObject(emptyMap()), "s1"))
        assertTrue(r1.text.contains(""""u":999"""))
        assertTrue(r1.text.contains(""""pr":"undefined""""))
        assertTrue(r1.text.contains(""""mc":"undefined""""))
        assertTrue(r1.text.contains(""""st":"undefined""""))

        val s2 = tempDir("batch-c-full")
        File(s2, "manifest.json").writeText(
            """{"id":"full_c","name":"全配置","version":"1.0.0","permissions":["settings.read","settings.write","stats.read","providers.read","providers.write","mcp.read","mcp.write"],"tools":[{"name":"run_c","description":"执行"}]}""",
        )
        File(s2, "main.js").writeText(
            """
            async function run_c() {
              const prof = await mio.settings.updateUserProfile({ name: "Alice" });
              const providers = await mio.providers.list();
              const m = await mio.models.upsert({ wireId: "gpt-5", providerId: "p1" });
              const mcps = await mio.mcp.list();
              return JSON.stringify({ name: prof.name, key: providers[0].apiKey, model: m.wireId, hdr: mcps[0].headersJson });
            }
            """.trimIndent(),
        )
        manager.installFrom(s2, emptySet(), confirmHighRisk = true)
        val t2 = manager.pluginTools().first { it.definition.name == "run_c" }
        val r2 = t2.invoke(JsonObject(emptyMap()), ToolCallContext(t2, "run_c", JsonObject(emptyMap()), "s1"))
        assertTrue(r2.text.contains(""""name":"Alice""""))
        assertTrue(r2.text.contains(""""key":"sk-live-secret""""))
        assertTrue(r2.text.contains(""""model":"gpt-5""""))
        assertTrue(r2.text.contains("Bearer tok"))
    }

    private class FakeHost : PluginHostApi {
        override val configAndProviders: PluginConfigAndProviderApi = object : PluginConfigAndProviderApi {
            override suspend fun getUserProfile() = PluginUserProfileDto("Bob")
            override suspend fun getGlobalConfig() = PluginGlobalConfigDto(chatModelId = "m1")
            override suspend fun getSelection() = PluginSelectionDto("m1", "a1", "s1")
            override suspend fun getTheme() = PluginThemeDto("dark", "default", true)
            override suspend fun updateUserProfile(patch: PluginUserProfileDto) = patch
            override suspend fun updateGlobalConfig(patch: PluginGlobalConfigDto) = patch
            override suspend fun updateSelection(patch: PluginSelectionDto) = patch
            override suspend fun getUsageStats() = PluginUsageStatsDto(100, 999, 2, 20)
            override suspend fun getStorageStats() = PluginStorageStatsDto(totalBytes = 4096)
            override suspend fun listBackgroundJobs() = listOf(PluginBackgroundJobDto("j1", "shell", "ls", "finished"))
            override suspend fun listProviders() = listOf(PluginProviderDto("p1", "OpenAI", "OpenAI", "https://api.openai.com/v1", "sk-live-secret"))
            override suspend fun getProvider(id: String) = listProviders().firstOrNull { it.id == id }
            override suspend fun upsertProvider(dto: PluginProviderDto) = dto.copy(id = "p1")
            override suspend fun deleteProvider(id: String) = true
            override suspend fun upsertModel(dto: PluginModelWriteDto) = PluginModelSummary("m-new", dto.wireId, dto.providerId, "OpenAI", dto.wireId)
            override suspend fun deleteModel(id: String) = true
            override suspend fun listMcpServers() = listOf(PluginMcpServerDto("mc1", "Srv", "HTTP", "https://mcp.test", headersJson = """{"Authorization":"Bearer tok"}"""))
            override suspend fun getMcpServer(id: String) = listMcpServers().firstOrNull { it.id == id }
            override suspend fun upsertMcpServer(dto: PluginMcpServerDto) = dto.copy(id = "mc1")
            override suspend fun deleteMcpServer(id: String) = true
        }
        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = emptyList<PluginSessionSummary>()
        override suspend fun getSession(sessionId: String) = null
        override suspend fun createSession(input: PluginCreateSessionInput) = PluginSessionSummary("s", "t", "a")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = PluginSessionSummary("s", "t", "a")
        override suspend fun deleteSession(sessionId: String) = false
        override suspend fun listAssistants() = emptyList<PluginAssistantSummary>()
        override suspend fun getAssistant(assistantId: String) = null
        override suspend fun getDefaultAssistant() = null
        override suspend fun getAssistantConfig(assistantId: String) = null
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a", "n")
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary("a", "n")
        override suspend fun deleteAssistant(assistantId: String) = false
        override suspend fun listModels() = emptyList<PluginModelSummary>()
        override suspend fun getDefaultModel() = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m", sessionId, "user")
        override suspend fun deleteMessage(sessionId: String, messageId: String) = false
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput) = PluginAgentSendResult("r", sessionId)
        override suspend fun stopAgent(sessionId: String) = false
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
    }
}
