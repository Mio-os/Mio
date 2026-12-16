package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginBackupEstimateDto
import com.mine.mio.core.domain.tool.PluginBackupExportResultDto
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginMobileStatusDto
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginNetworkLogDto
import com.mine.mio.core.domain.tool.PluginOrphanCleanResultDto
import com.mine.mio.core.domain.tool.PluginOrphanReportDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginPetSettingsDto
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginSystemPermissionsDto
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// Batch D（backup / storage / debug / device）第三级权限门禁与调用闭环单测。
class PluginSystemBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `Batch D 四项权限均为第三级且严格按权挂载与调用`() = runBlocking {
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.BACKUP_MANAGE.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.STORAGE_CLEAN.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.DEBUG_READ.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.DEVICE_CONTROL.tier)
        val manager = PluginManager(tempDir("batch-d"), hostApiProvider = { FakeHost() }, jsEngine = NodeTestJsEngine())

        val sDeny = tempDir("batch-d-deny")
        File(sDeny, "manifest.json").writeText(
            """{"id":"deny_d","name":"无权D","version":"1.0.0","permissions":["http"],"tools":[{"name":"probe_d","description":"探测"}]}""",
        )
        File(sDeny, "main.js").writeText(
            """async function probe_d() { return JSON.stringify({ b: typeof mio.backup, st: typeof mio.storage, db: typeof mio.debug, dv: typeof mio.device }); }""",
        )
        manager.installFrom(sDeny, emptySet(), confirmHighRisk = true)
        val tDeny = manager.pluginTools().first { it.definition.name == "probe_d" }
        val rDeny = tDeny.invoke(JsonObject(emptyMap()), ToolCallContext(tDeny, "probe_d", JsonObject(emptyMap()), "s1"))
        assertTrue(rDeny.text.contains(""""b":"undefined""""))
        assertTrue(rDeny.text.contains(""""st":"undefined""""))
        assertTrue(rDeny.text.contains(""""db":"undefined""""))
        assertTrue(rDeny.text.contains(""""dv":"undefined""""))

        val sFull = tempDir("batch-d-full")
        File(sFull, "manifest.json").writeText(
            """{"id":"full_d","name":"系统全权","version":"1.0.0","permissions":["backup.manage","storage.clean","debug.read","device.control"],"tools":[{"name":"run_d","description":"系统调用"}]}""",
        )
        File(sFull, "main.js").writeText(
            """
            async function run_d() {
              const est = await mio.backup.summary();
              const exp = await mio.backup.exportBackup({ fileName: "snap.zip" });
              const rep = await mio.storage.scanOrphans();
              const cln = await mio.storage.cleanOrphans(["session_logs"]);
              const logs = await mio.debug.networkLogs(10);
              const lc = await mio.debug.logcat(5);
              const perm = await mio.device.permissions();
              const mob = await mio.device.mobileStatus();
              const pet = await mio.device.updatePetSettings({ showInApp: false, autoSpeak: true });
              return JSON.stringify({ estBytes: est.totalBytes, expOk: exp.ok, orphans: rep.totalCount, deleted: cln.deletedItems, netCount: logs.length, lcCount: lc.length, notif: perm.notificationAllowed, adb: mob.adbState, autoSpeak: pet.autoSpeak });
            }
            """.trimIndent(),
        )
        manager.installFrom(sFull, emptySet(), confirmHighRisk = true)
        val tFull = manager.pluginTools().first { it.definition.name == "run_d" }
        val rFull = tFull.invoke(JsonObject(emptyMap()), ToolCallContext(tFull, "run_d", JsonObject(emptyMap()), "s1"))
        assertTrue(rFull.text.contains(""""estBytes":8192"""))
        assertTrue(rFull.text.contains(""""expOk":true"""))
        assertTrue(rFull.text.contains(""""orphans":3"""))
        assertTrue(rFull.text.contains(""""deleted":3"""))
        assertTrue(rFull.text.contains(""""netCount":1"""))
        assertTrue(rFull.text.contains(""""lcCount":2"""))
        assertTrue(rFull.text.contains(""""notif":true"""))
        assertTrue(rFull.text.contains(""""adb":"ready""""))
        assertTrue(rFull.text.contains(""""autoSpeak":true"""))
    }

    private class FakeHost : PluginHostApi {
        override val system: PluginSystemApi = object : PluginSystemApi {
            override suspend fun estimateBackup() = PluginBackupEstimateDto(8192)
            override suspend fun exportBackup(fileName: String?) = PluginBackupExportResultDto(true, "/tmp/snap.zip", 8192)
            override suspend fun scanOrphans() = PluginOrphanReportDto(3, 1024, 1L)
            override suspend fun cleanOrphans(categories: List<String>) = PluginOrphanCleanResultDto(3, 1024)
            override suspend fun listNetworkLogs(limit: Int) = listOf(PluginNetworkLogDto("n1", 1L, "GET", "https://a.test", 200))
            override suspend fun clearNetworkLogs() = true
            override suspend fun readRecentLogcat(limit: Int) = listOf("line1", "line2")
            override suspend fun getSystemPermissions() = PluginSystemPermissionsDto(notificationAllowed = true)
            override suspend fun getMobileStatus() = PluginMobileStatusDto(accessibilityEnabled = true, adbState = "ready")
            override suspend fun getPetSettings() = PluginPetSettingsDto(showInApp = true)
            override suspend fun updatePetSettings(patch: PluginPetSettingsDto) = patch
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
