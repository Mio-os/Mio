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
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginKnowledgeBaseSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeHitSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeSearchSummary
import com.mine.mio.core.domain.tool.PluginMemoryFileSummary
import com.mine.mio.core.domain.tool.PluginMemoryWriteInput
import com.mine.mio.core.domain.tool.PluginMemoryWriteOutcome
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPresetDto
import com.mine.mio.core.domain.tool.PluginRegexDto
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginToolCallResult
import com.mine.mio.core.domain.tool.PluginToolSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginWorldBookDto
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// Phase 3 扩展宿主 API 权限门禁与 JS 桥单测：
// 覆盖读写分离（只读权限绝不挂载写方法）、未声明权限一律 undefined、六大扩展命名空间直通。
class PluginExtendedBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `只读权限只挂读方法，未声明的写方法与工具调用一律 undefined`() = runBlocking {
        val manager = PluginManager(tempDir("p3-ro"), hostApiProvider = { StubHost(FakeExtended()) }, jsEngine = NodeTestJsEngine())
        val staging = tempDir("p3-ro-stage")
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "readonly_probe",
              "name": "只读探针",
              "version": "1.0.0",
              "permissions": ["memory.read", "presets.read"],
              "tools": [{ "name": "probe", "description": "探测扩展只读边界" }]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText(
            """
            async function probe() {
              return JSON.stringify({
                memRead: typeof mio.memory.list,
                memWrite: typeof mio.memory.write,
                presetRead: typeof mio.presets.list,
                presetWrite: typeof mio.presets.upsert,
                tools: typeof mio.tools,
                knowledge: typeof mio.knowledge
              });
            }
            """.trimIndent(),
        )
        manager.installFrom(staging, emptySet())
        val t = manager.pluginTools().single()
        val empty = JsonObject(emptyMap())
        val out = t.invoke(empty, ToolCallContext(t, t.definition.name, empty, "s1")).text
        assertTrue(out.contains(""""memRead":"function""""))
        assertTrue(out.contains(""""memWrite":"undefined""""))
        assertTrue(out.contains(""""presetRead":"function""""))
        assertTrue(out.contains(""""presetWrite":"undefined""""))
        assertTrue(out.contains(""""tools":"undefined""""))
        assertTrue(out.contains(""""knowledge":"undefined""""))
    }

    @Test
    fun `声明全部二期扩展权限时 tools memory knowledge presets worldbooks regex 全通`() = runBlocking {
        val ext = FakeExtended()
        val manager = PluginManager(tempDir("p3-full"), hostApiProvider = { StubHost(ext) }, jsEngine = NodeTestJsEngine())
        val staging = tempDir("p3-full-stage")
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "full_p3",
              "name": "全量二期测试",
              "version": "1.0.0",
              "permissions": ["tools.invoke", "memory.read", "memory.write", "knowledge.read", "presets.read", "presets.write"],
              "tools": [{ "name": "run_all", "description": "验证二期全量 API" }]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText(
            """
            async function run_all() {
              const tools = await mio.tools.list();
              const callRes = await mio.tools.call("web_search", { q: "mio" });
              const wMem = await mio.memory.write({ scopeType: "global", category: "profile", name: "prefs", content: "likes kotlin" });
              const rMem = await mio.memory.read({ scopeType: "global", category: "profile", name: "prefs" });
              const kbHit = await mio.knowledge.search("kb-1", "架构", 2);
              const preset = await mio.presets.upsert({ name: "默认预设", entries: [] });
              const wb = await mio.worldbooks.upsert({ name: "设定书", entries: [] });
              const rx = await mio.regex.upsert({ name: "去空行", findRegex: "\\n\\n", replaceString: "\\n" });
              return JSON.stringify({
                toolCount: tools.length,
                callText: callRes.text,
                memOk: wMem.ok,
                memName: rMem.name,
                hitCount: kbHit.hits.length,
                presetId: preset.id,
                wbId: wb.id,
                rxId: rx.id
              });
            }
            """.trimIndent(),
        )
        manager.installFrom(staging, emptySet())
        val t = manager.pluginTools().single()
        val empty = JsonObject(emptyMap())
        val out = t.invoke(empty, ToolCallContext(t, t.definition.name, empty, "s1")).text
        assertTrue(out.contains(""""toolCount":1"""))
        assertTrue(out.contains(""""callText":"ok:web_search""""))
        assertTrue(out.contains(""""memOk":true"""))
        assertTrue(out.contains(""""memName":"prefs""""))
        assertTrue(out.contains(""""hitCount":1"""))
        assertTrue(out.contains(""""presetId":"p-new""""))
        assertTrue(out.contains(""""wbId":"wb-new""""))
        assertTrue(out.contains(""""rxId":"rx-new""""))
    }

    private class FakeExtended : PluginHostExtendedApi {
        private var storedMem: PluginMemoryFileSummary? = null
        override suspend fun listTools() = listOf(PluginToolSummary("web_search", "联网搜索", "local", "web"))
        override suspend fun callTool(name: String, arguments: JsonObject, sessionId: String?) = PluginToolCallResult("ok:$name")
        override suspend fun listMemory(scopeType: String, scopeId: String) = listOfNotNull(storedMem)
        override suspend fun readMemory(scopeType: String, scopeId: String, category: String, name: String) = storedMem
        override suspend fun writeMemory(input: PluginMemoryWriteInput): PluginMemoryWriteOutcome {
            storedMem = PluginMemoryFileSummary(input.scopeType, input.scopeId, input.category, input.name, content = input.content)
            return PluginMemoryWriteOutcome(true, "ok", storedMem)
        }
        override suspend fun deleteMemory(scopeType: String, scopeId: String, category: String, name: String, ifVersion: String?) =
            PluginMemoryWriteOutcome(true, "ok")
        override suspend fun listKnowledgeBases() = listOf(PluginKnowledgeBaseSummary("kb-1", "技术库"))
        override suspend fun searchKnowledge(kbId: String, query: String, topK: Int?) =
            PluginKnowledgeSearchSummary(listOf(PluginKnowledgeHitSummary("c1", "arch.md", "分层架构", 0.92f)), 1, 1, 0.92f)
        override suspend fun listPresets() = emptyList<PluginPresetDto>()
        override suspend fun getPreset(id: String) = null
        override suspend fun upsertPreset(preset: PluginPresetDto) = preset.copy(id = "p-new")
        override suspend fun deletePreset(id: String) = true
        override suspend fun listWorldBooks(assistantId: String?) = emptyList<PluginWorldBookDto>()
        override suspend fun getWorldBook(id: String) = null
        override suspend fun upsertWorldBook(worldBook: PluginWorldBookDto) = worldBook.copy(id = "wb-new")
        override suspend fun deleteWorldBook(id: String) = true
        override suspend fun listRegex(assistantId: String?, presetId: String?) = emptyList<PluginRegexDto>()
        override suspend fun getRegex(id: String) = null
        override suspend fun upsertRegex(script: PluginRegexDto) = script.copy(id = "rx-new")
        override suspend fun deleteRegex(id: String) = true
    }

    private class StubHost(override val extended: PluginHostExtendedApi) : PluginHostApi {
        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = emptyList<PluginSessionSummary>()
        override suspend fun getSession(sessionId: String) = null
        override suspend fun createSession(input: PluginCreateSessionInput) = PluginSessionSummary("s1", "", "a1")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = PluginSessionSummary(sessionId, "", "a1")
        override suspend fun deleteSession(sessionId: String) = true
        override suspend fun listAssistants() = emptyList<PluginAssistantSummary>()
        override suspend fun getAssistant(assistantId: String) = null
        override suspend fun getDefaultAssistant() = null
        override suspend fun getAssistantConfig(assistantId: String) = null
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a1", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, "")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = emptyList<PluginModelSummary>()
        override suspend fun getDefaultModel() = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, "user")
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput) = PluginAgentSendResult("r1", sessionId)
        override suspend fun stopAgent(sessionId: String) = false
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
    }
}
