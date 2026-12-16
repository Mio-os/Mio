package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 宿主 API 权限门禁与通用后台运行时（PluginRuntimeBridge）单测：
// 覆盖 manifest 校验、权限风险分级、未声明权限 JS 不可见、已声明能力直通与 onStart/onPoll/onEvent。
class PluginHostAndRuntimeTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private fun runtimeManifest(
        permissions: String = """["runtime","agent.send","sessions.write","sessions.read"]""",
    ) = """
        {
          "id": "echo_runtime",
          "name": "回声运行器",
          "version": "1.0.0",
          "permissions": $permissions,
          "settings": [
            { "key": "token", "label": "Token", "type": "secret", "required": true }
          ],
          "runtime": {
            "onStart": "on_start",
            "onPoll": "on_poll",
            "pollIntervalMs": 1000,
            "onEvent": "on_event",
            "events": ["turn.committed", "turn.error"]
          }
        }
    """.trimIndent()

    @Test
    fun `权限分级准确且缺 runtime 权限或钩子函数均拒装`() {
        assertEquals(PluginPermissionTier.STANDARD, PluginPermission.HTTP.tier)
        assertEquals(PluginPermissionTier.PRIVACY, PluginPermission.MESSAGES_READ.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.SESSIONS_WRITE.tier)

        assertThrows(PluginException::class.java) {
            PluginManifestParser.parse(runtimeManifest(permissions = """["http"]"""))
        }
        val dir = tempDir("rt-precheck")
        File(dir, "manifest.json").writeText(runtimeManifest())
        File(dir, "main.js").writeText("function on_start() {}\nfunction on_poll() {}")
        val manager = PluginManager(tempDir("rt-plugins"), jsEngine = NodeTestJsEngine())
        val ex = assertThrows(PluginException::class.java) {
            runBlocking { manager.installFrom(dir, emptySet(), confirmHighRisk = true) }
        }
        assertTrue(ex.message.orEmpty().contains("on_event"))
    }

    @Test
    fun `未声明的内部 API 在沙箱中一律 undefined，已声明的正常调用`() = runBlocking {
        val fakeHost = FakeHostApi()
        val manager = PluginManager(tempDir("perm-gate"), hostApiProvider = { fakeHost }, jsEngine = NodeTestJsEngine())
        val staging = tempDir("perm-stage")
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "probe",
              "name": "权限探针",
              "version": "1.0.0",
              "permissions": ["sessions.read", "agent.send"],
              "tools": [
                { "name": "check_api", "description": "探测可见 API" }
              ]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText(
            """
            async function check_api() {
              const sList = await mio.sessions.list({});
              const hasWrite = typeof mio.sessions.create;
              const hasMessages = typeof mio.messages;
              const hasModels = typeof mio.models;
              const sendRes = await mio.agent.send(sList[0].id, { text: "hello" });
              return JSON.stringify({
                count: sList.length,
                hasWrite,
                hasMessages,
                hasModels,
                runId: sendRes.runId
              });
            }
            """.trimIndent(),
        )
        manager.installFrom(staging, emptySet(), confirmHighRisk = true)
        val tool = manager.pluginTools().single()
        val emptyArgs = JsonObject(emptyMap())
        val out = tool.invoke(emptyArgs, ToolCallContext(tool = tool, name = tool.definition.name, arguments = emptyArgs, sessionId = "s1"))
        assertTrue(out.text.contains(""""count":1"""))
        assertTrue(out.text.contains(""""hasWrite":"undefined""""))
        assertTrue(out.text.contains(""""hasMessages":"undefined""""))
        assertTrue(out.text.contains(""""hasModels":"undefined""""))
        assertTrue(out.text.contains(""""runId":"run-1""""))
    }

    @Test
    fun `PluginRuntimeBridge 正常驱动 onStart onPoll onEvent 并回写 kv`() = runBlocking {
        val fakeHost = FakeHostApi()
        val manager = PluginManager(tempDir("rt-bridge"), hostApiProvider = { fakeHost }, jsEngine = NodeTestJsEngine())
        val staging = tempDir("rt-stage")
        File(staging, "manifest.json").writeText(runtimeManifest())
        File(staging, "main.js").writeText(
            """
            async function on_start() {
              await mio.kv.set("started", "yes");
            }
            async function on_poll() {
              const created = await mio.sessions.create({ title: "来自轮询" });
              await mio.kv.set("created_sid", created.id);
              await mio.agent.send(created.id, { text: "ping" });
            }
            async function on_event(ev) {
              await mio.kv.set("last_event", ev.type + ":" + ev.text);
            }
            """.trimIndent(),
        )
        manager.installFrom(staging, emptySet(), confirmHighRisk = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bridge = PluginRuntimeBridge(manager, scope)
            assertEquals(listOf("Token"), bridge.descriptors.value.single().missingRequiredSettings)

            manager.setConfigValue("echo_runtime", "token", "secret-ok")
            bridge.start("echo_runtime")
            bridge.poll("echo_runtime")
            bridge.dispatchEvent(
                "echo_runtime",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_COMMITTED,
                    sessionId = "s-created",
                    text = "pong",
                    initiatedBySelf = true,
                ),
            )
            assertEquals("yes", manager.storage.kvGet("echo_runtime", "started"))
            assertEquals("s-created", manager.storage.kvGet("echo_runtime", "created_sid"))
            assertEquals("turn.committed:pong", manager.storage.kvGet("echo_runtime", "last_event"))
            assertEquals(1, fakeHost.sent.size)
        } finally {
            scope.cancel()
        }
    }

    private class FakeHostApi : PluginHostApi {
        val sent = mutableListOf<Triple<String, String, PluginAgentSendInput>>()
        private val sessions = mutableListOf(PluginSessionSummary(id = "s-existing", title = "旧会话", assistantId = "a1"))
        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = sessions.toList()
        override suspend fun getSession(sessionId: String) = sessions.firstOrNull { it.id == sessionId }
        override suspend fun createSession(input: PluginCreateSessionInput) =
            PluginSessionSummary(id = "s-created", title = input.title, assistantId = input.assistantId ?: "a1")
                .also { sessions += it }
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) =
            sessions.first { it.id == sessionId }.copy(title = input.title ?: "更新")
        override suspend fun deleteSession(sessionId: String) = sessions.removeIf { it.id == sessionId }
        override suspend fun listAssistants() = listOf(PluginAssistantSummary("a1", "默认助手"))
        override suspend fun getAssistant(assistantId: String) = listAssistants().firstOrNull { it.id == assistantId }
        override suspend fun getDefaultAssistant() = listAssistants().first()
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary(chatModelId = "m1")
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a-new", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) =
            PluginAssistantSummary(assistantId, input.name ?: "默认助手")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = listOf(PluginModelSummary("m1", "GPT", "p1"))
        override suspend fun getDefaultModel() = listModels().first()
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) =
            PluginMessageSummary("msg-1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
            sent += Triple(pluginId, sessionId, input)
            return PluginAgentSendResult(runId = "run-${sent.size}", sessionId = sessionId)
        }
        override suspend fun stopAgent(sessionId: String) = true
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(running = false)
    }
}
