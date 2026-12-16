package com.mine.mio.core.plugin

import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.tool.PluginAgentCompactResult
import com.mine.mio.core.domain.tool.PluginAgentRegenerateResult
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentSteerInput
import com.mine.mio.core.domain.tool.PluginAgentSteerResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateKnowledgeBaseInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginImportKnowledgeTextInput
import com.mine.mio.core.domain.tool.PluginKnowledgeBaseSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeDocumentSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeSearchSummary
import com.mine.mio.core.domain.tool.PluginMemoryFileSummary
import com.mine.mio.core.domain.tool.PluginMemoryWriteInput
import com.mine.mio.core.domain.tool.PluginMemoryWriteOutcome
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginPresetDto
import com.mine.mio.core.domain.tool.PluginRegexDto
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginToolCallResult
import com.mine.mio.core.domain.tool.PluginToolSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 覆盖统一信号灯清单校验、prompt.transform 无损改写 + prefix_revision、runtime 权限发射 custom.*、
// 以及 sessions.getConfig/updateConfig、agent.steer/regenerate/compact 与 knowledge.write 门控桥。
class PluginUnifiedSignalsAndBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `清单校验拒绝旧事件名并支持统一信号灯与前缀通配订阅`() {
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.KNOWLEDGE_WRITE.tier)

        // 旧事件名一律拒绝
        listOf("turn.ended", "turn.failed", "session.delete").forEach { legacy ->
            assertThrows(PluginException::class.java) {
                PluginManifestParser.parse(
                    """
                    {
                      "id": "legacy_bad",
                      "name": "Legacy",
                      "version": "1.0.0",
                      "permissions": ["runtime"],
                      "runtime": { "onEvent": "on_event", "events": ["$legacy"] }
                    }
                    """.trimIndent(),
                )
            }
        }
        assertThrows(PluginException::class.java) {
            PluginManifestParser.parse(
                """
                {
                  "id": "legacy_hook_bad",
                  "name": "LegacyHook",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [{ "event": "session.delete", "handler": "on_del" }]
                }
                """.trimIndent(),
            )
        }

        // ws.* 通配需要 ws 权限
        assertThrows(PluginException::class.java) {
            PluginManifestParser.parse(
                """
                {
                  "id": "ws_no_perm",
                  "name": "WsNoPerm",
                  "version": "1.0.0",
                  "permissions": ["runtime"],
                  "runtime": { "onEvent": "on_event", "events": ["ws.*"] }
                }
                """.trimIndent(),
            )
        }

        // 新标准灯、前缀通配与 custom.* 均合法
        val parsed = PluginManifestParser.parse(
            """
            {
              "id": "signal_ok",
              "name": "SignalOK",
              "version": "1.0.0",
              "permissions": ["runtime", "ws"],
              "runtime": {
                "onEvent": "on_event",
                "events": ["turn.*", "tool.after", "compact.done", "session.created", "ws.*", "custom.order.*", "custom.ping"]
              }
            }
            """.trimIndent(),
        )
        assertEquals(7, parsed.runtime?.events?.size)
        assertTrue(PluginSignalEvents.matchesSubscription("turn.*", PluginSignalEvents.TURN_SETTLED))
        assertTrue(PluginSignalEvents.matchesSubscription("custom.order.*", "custom.order.paid"))
        assertFalse(PluginSignalEvents.matchesSubscription("*", PluginSignalEvents.WS_MESSAGE))
        assertTrue(PluginSignalEvents.matchesSubscription("*", PluginSignalEvents.TOOL_AFTER))
    }

    @Test
    fun `prompt_transform 无损保留原生工具调用与附件且 prompt_prefix_revision 返回缓存指纹`() = runBlocking {
        val dir = tempDir("prompt-transform")
        val staging = File(dir, "stage").apply { mkdirs() }
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "prompt_ext",
              "name": "PromptExt",
              "version": "1.0.0",
              "permissions": ["agent.hooks"],
              "hooks": [
                { "event": "prompt.transform", "handler": "transform_msgs", "priority": 50 },
                { "event": "prompt.prefix_revision", "handler": "prefix_rev", "priority": 50 }
              ]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText(
            """
            function transform_msgs(ctx) {
              return {
                messages: ctx.messages.map(m => ({
                  index: m.index,
                  role: m.role,
                  text: m.role === "user" ? "[TAG] " + m.text : m.text
                }))
              };
            }
            function prefix_rev(ctx) {
              return { revision: "rev:" + ctx.assistantId + ":" + ctx.presetId };
            }
            """.trimIndent(),
        )
        val engine = NodeTestJsEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val manager = PluginManager(File(dir, "plugins"), jsEngine = engine)
            manager.installFrom(staging, emptySet(), confirmHighRisk = true)
            val registry = TurnPipelineRegistry()
            val bridge = PluginAgentHookBridge(manager, registry, scope, engine = engine)
            try {
                val contributors = registry.promptContributors()
                assertEquals(2, contributors.size)

                val assistant = Assistant(id = "a1", name = "Mio", avatar = "")
                val cfg = SessionConfig(presetId = "p-custom")
                val ctx = PromptContributionContext(
                    sessionId = "s1",
                    assistant = assistant,
                    config = cfg,
                    modelWireId = "gpt-5",
                    history = emptyList(),
                    userInputText = "hello",
                    toolNames = emptySet(),
                    systemPromptOverride = "",
                )
                val call = ToolCall("call-1", "read_file", buildJsonObject { put("path", "a.txt") })
                val img = PromptImage("file:///a.png")
                val original = listOf(
                    PromptMessage(role = "user", texts = listOf("hello"), images = listOf(img)),
                    PromptMessage(role = "assistant", texts = listOf("calling"), toolCalls = listOf(call)),
                    PromptMessage(role = "tool", texts = listOf("ok"), toolCallId = "call-1", toolName = "read_file"),
                )
                val transformed = contributors.fold(original) { acc, c -> c.transformMessages(ctx, acc) }
                assertEquals(listOf("[TAG] hello"), transformed[0].texts)
                assertEquals(listOf(img), transformed[0].images)
                assertEquals(listOf(call), transformed[1].toolCalls)
                assertEquals("call-1", transformed[2].toolCallId)
                assertEquals("read_file", transformed[2].toolName)

                val revs = contributors.mapNotNull { it.prefixRevision("s1", assistant, cfg, "gpt-5") }
                assertEquals(listOf("rev:a1:p-custom"), revs)
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }

    @Test
    fun `runtime 权限即可发射 custom 信号灯且新宿主桥按权限精准放行`() = runBlocking {
        val bus = HarnessEventBus()
        val observedCustom = mutableListOf<Pair<String, PluginCustomEventPayload>>()
        bus.onRawPrefix("custom.") { name, payload, _ ->
            if (payload is PluginCustomEventPayload) observedCustom += name to payload
        }
        val fakeHost = FakeExtendedHost()
        val dir = tempDir("new-bridges")
        val engine = NodeTestJsEngine()
        try {
            val manager = PluginManager(
                pluginsDir = File(dir, "plugins"),
                hostApiProvider = { fakeHost },
                jsEngine = engine,
                harnessEventsProvider = { bus },
            )
            // 插件 A：持有 runtime + sessions + agent.send + knowledge.read/write
            val stageA = File(dir, "stageA").apply { mkdirs() }
            File(stageA, "manifest.json").writeText(
                """
                {
                  "id": "full_probe",
                  "name": "FullProbe",
                  "version": "1.0.0",
                  "permissions": ["runtime", "sessions.read", "sessions.write", "agent.send", "knowledge.read", "knowledge.write"],
                  "tools": [{ "name": "run_probe", "description": "验证全套新口" }]
                }
                """.trimIndent(),
            )
            File(stageA, "main.js").writeText(
                """
                async function run_probe() {
                  await mio.events.emit("custom.signal_fired", { ok: true }, { sessionId: "s1" });
                  const cfg1 = await mio.sessions.getConfig("s1");
                  const cfg2 = await mio.sessions.updateConfig("s1", { presetId: "p2" });
                  const st = await mio.agent.steer("s1", { text: "插话" });
                  const rg = await mio.agent.regenerate("s1");
                  const cp = await mio.agent.compact("s1");
                  const kb = await mio.knowledge.createBase({ name: "新库" });
                  const doc = await mio.knowledge.importText(kb.id, { fileName: "a.md", text: "正文" });
                  const docs = await mio.knowledge.listDocuments(kb.id);
                  const delDoc = await mio.knowledge.deleteDocument(doc.id);
                  const delKb = await mio.knowledge.deleteBase(kb.id);
                  return JSON.stringify({ cfg1, cfg2, st, rg, cp, kb, doc, docsCount: docs.length, delDoc, delKb });
                }
                """.trimIndent(),
            )
            manager.installFrom(stageA, emptySet(), confirmHighRisk = true)
            val toolA = manager.pluginTools().single { it.definition.name == "run_probe" }
            val outA = toolA.invoke(JsonObject(emptyMap()), ToolCallContext(toolA, "run_probe", JsonObject(emptyMap()), "s1"))
            assertFalse(outA.isError, outA.text)
            assertTrue(outA.text.contains(""""presetId":"p2""""))
            assertTrue(outA.text.contains(""""queued":true"""))
            assertTrue(outA.text.contains(""""started":true"""))
            assertTrue(outA.text.contains(""""compacted":true"""))
            assertTrue(outA.text.contains(""""docsCount":1"""))
            assertTrue(outA.text.contains(""""delDoc":true"""))
            assertTrue(outA.text.contains(""""delKb":true"""))
            assertEquals(1, observedCustom.size)
            assertEquals("custom.signal_fired", observedCustom[0].first)
            assertEquals("full_probe", observedCustom[0].second.sourcePluginId)

            // 插件 B：只有 knowledge.read，没有 knowledge.write → 写方法一律 undefined
            val stageB = File(dir, "stageB").apply { mkdirs() }
            File(stageB, "manifest.json").writeText(
                """
                {
                  "id": "ro_probe",
                  "name": "ReadOnlyProbe",
                  "version": "1.0.0",
                  "permissions": ["knowledge.read"],
                  "tools": [{ "name": "check_ro", "description": "验证只读门控" }]
                }
                """.trimIndent(),
            )
            File(stageB, "main.js").writeText(
                """
                async function check_ro() {
                  return JSON.stringify({
                    listDocs: typeof mio.knowledge.listDocuments,
                    createBase: typeof mio.knowledge.createBase,
                    importText: typeof mio.knowledge.importText,
                    deleteDoc: typeof mio.knowledge.deleteDocument,
                    emit: typeof mio.events
                  });
                }
                """.trimIndent(),
            )
            manager.installFrom(stageB, emptySet(), confirmHighRisk = true)
            val toolB = manager.pluginTools().single { it.definition.name == "check_ro" }
            val outB = toolB.invoke(JsonObject(emptyMap()), ToolCallContext(toolB, "check_ro", JsonObject(emptyMap()), "s1"))
            assertTrue(outB.text.contains(""""listDocs":"function""""))
            assertTrue(outB.text.contains(""""createBase":"undefined""""))
            assertTrue(outB.text.contains(""""importText":"undefined""""))
            assertTrue(outB.text.contains(""""deleteDoc":"undefined""""))
            assertTrue(outB.text.contains(""""emit":"undefined""""))
        } finally {
            engine.close()
        }
    }

    private class FakeExtendedHost : PluginHostApi {
        private var sessionCfg: JsonObject = buildJsonObject { put("presetId", "p1") }
        private val docs = mutableListOf<PluginKnowledgeDocumentSummary>()

        override val extended: PluginHostExtendedApi = object : PluginHostExtendedApi {
            override suspend fun listTools() = emptyList<PluginToolSummary>()
            override suspend fun callTool(name: String, arguments: JsonObject, sessionId: String?) = PluginToolCallResult("")
            override suspend fun listMemory(scopeType: String, scopeId: String) = emptyList<PluginMemoryFileSummary>()
            override suspend fun readMemory(scopeType: String, scopeId: String, category: String, name: String) = null
            override suspend fun writeMemory(input: PluginMemoryWriteInput) = PluginMemoryWriteOutcome(true, "ok")
            override suspend fun deleteMemory(scopeType: String, scopeId: String, category: String, name: String, ifVersion: String?) = PluginMemoryWriteOutcome(true, "ok")
            override suspend fun listKnowledgeBases() = emptyList<PluginKnowledgeBaseSummary>()
            override suspend fun searchKnowledge(kbId: String, query: String, topK: Int?) = PluginKnowledgeSearchSummary()
            override suspend fun listKnowledgeDocuments(kbId: String) = docs.filter { it.kbId == kbId }
            override suspend fun createKnowledgeBase(input: PluginCreateKnowledgeBaseInput) =
                PluginKnowledgeBaseSummary("kb-1", input.name, input.embeddingModelId, input.rerankModelId, input.topK, input.threshold)
            override suspend fun deleteKnowledgeBase(kbId: String) = kbId == "kb-1"
            override suspend fun importKnowledgeText(kbId: String, input: PluginImportKnowledgeTextInput): PluginKnowledgeDocumentSummary {
                val created = PluginKnowledgeDocumentSummary("doc-1", kbId, input.fileName, "ready", 2, 1L)
                docs += created
                return created
            }
            override suspend fun deleteKnowledgeDocument(docId: String) = docs.removeIf { it.id == docId }
            override suspend fun listPresets() = emptyList<PluginPresetDto>()
            override suspend fun getPreset(id: String) = null
            override suspend fun upsertPreset(preset: PluginPresetDto) = preset
            override suspend fun deletePreset(id: String) = false
            override suspend fun listRegex(assistantId: String?) = emptyList<PluginRegexDto>()
            override suspend fun getRegex(id: String) = null
            override suspend fun upsertRegex(script: PluginRegexDto) = script
            override suspend fun deleteRegex(id: String) = false
        }

        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = emptyList<PluginSessionSummary>()
        override suspend fun getSession(sessionId: String) = null
        override suspend fun getSessionConfig(sessionId: String) = sessionCfg
        override suspend fun createSession(input: PluginCreateSessionInput) = PluginSessionSummary("s1", input.title, "a1")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = PluginSessionSummary(sessionId, input.title ?: "", "a1")
        override suspend fun updateSessionConfig(sessionId: String, patch: JsonObject): JsonObject {
            sessionCfg = JsonObject(sessionCfg + patch)
            return sessionCfg
        }
        override suspend fun deleteSession(sessionId: String) = true
        override suspend fun listAssistants() = emptyList<PluginAssistantSummary>()
        override suspend fun getAssistant(assistantId: String) = null
        override suspend fun getDefaultAssistant() = null
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary()
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a1", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, input.name ?: "")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = emptyList<PluginModelSummary>()
        override suspend fun getDefaultModel() = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput) = PluginAgentSendResult("r1", sessionId)
        override suspend fun stopAgent(sessionId: String) = true
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
        override suspend fun steerAgent(pluginId: String, sessionId: String, input: PluginAgentSteerInput) = PluginAgentSteerResult(true, sessionId)
        override suspend fun regenerateAgent(pluginId: String, sessionId: String, messageId: String?) = PluginAgentRegenerateResult(true, "r-regen", sessionId, messageId ?: "m-last")
        override suspend fun compactSession(sessionId: String) = PluginAgentCompactResult(true, sessionId, "压缩摘要", 4)
    }
}
