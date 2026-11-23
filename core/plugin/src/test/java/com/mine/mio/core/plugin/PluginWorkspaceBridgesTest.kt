package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginAutomationTaskDto
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginFlowExecutionSummary
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginSkillSummaryDto
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginWorkEnvFileEntryDto
import com.mine.mio.core.domain.tool.PluginWorkEnvFileTextDto
import com.mine.mio.core.domain.tool.PluginWorkEnvSummary
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.FlowGraph
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// Batch B（workenv / flows / automation / skills / sessions.fork）权限隔离与调用单测。
class PluginWorkspaceBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `读写权限分离且声明全量 Batch B 权限后可正常调用`() = runBlocking {
        val manager = PluginManager(tempDir("batch-b"), hostApiProvider = { FakeHost() }, jsEngine = NodeTestJsEngine())

        val sRo = tempDir("batch-b-ro")
        File(sRo, "manifest.json").writeText(
            """{"id":"ro_b","name":"只读B","version":"1.0.0","permissions":["workenv.read","flows.read","automation.read","skills.read"],"tools":[{"name":"probe_ro","description":"只读探测"}]}""",
        )
        File(sRo, "main.js").writeText(
            """async function probe_ro() { return JSON.stringify({ wWrite: typeof mio.workenv.writeText, fUpsert: typeof mio.flows.upsert, aTrig: typeof mio.automation.trigger, skDel: typeof mio.skills.delete, fork: typeof mio.sessions }); }""",
        )
        manager.installFrom(sRo, emptySet())
        val tRo = manager.pluginTools().first { it.definition.name == "probe_ro" }
        val rRo = tRo.invoke(JsonObject(emptyMap()), ToolCallContext(tRo, "probe_ro", JsonObject(emptyMap()), "s1"))
        assertTrue(rRo.text.contains(""""wWrite":"undefined""""))
        assertTrue(rRo.text.contains(""""fUpsert":"undefined""""))
        assertTrue(rRo.text.contains(""""aTrig":"undefined""""))
        assertTrue(rRo.text.contains(""""skDel":"undefined""""))
        assertTrue(rRo.text.contains(""""fork":"undefined""""))

        val sRw = tempDir("batch-b-rw")
        File(sRw, "manifest.json").writeText(
            """{"id":"rw_b","name":"读写B","version":"1.0.0","permissions":["workenv.read","workenv.write","flows.read","flows.write","automation.read","automation.write","skills.read","skills.write","sessions.fork"],"tools":[{"name":"run_b","description":"读写调用"}]}""",
        )
        File(sRw, "main.js").writeText(
            """
            async function run_b() {
              const env = await mio.workenv.create("demo");
              const okW = await mio.workenv.writeText(env.id, "a.txt", "hi");
              const txt = await mio.workenv.readText(env.id, "a.txt");
              const fl = await mio.flows.upsert({ name: "F1" });
              const exs = await mio.flows.executions("s1");
              const au = await mio.automation.upsert({ title: "T1" });
              const trig = await mio.automation.trigger(au.id, "s1");
              const okSk = await mio.skills.write("my-skill", "body");
              const skBody = await mio.skills.read("my-skill");
              const forked = await mio.sessions.fork("s1");
              return JSON.stringify({ okW, txt: txt.text, flowName: fl.name, exCount: exs.length, trig, okSk, skBody, forkedId: forked.id });
            }
            """.trimIndent(),
        )
        manager.installFrom(sRw, emptySet())
        val tRw = manager.pluginTools().first { it.definition.name == "run_b" }
        val rRw = tRw.invoke(JsonObject(emptyMap()), ToolCallContext(tRw, "run_b", JsonObject(emptyMap()), "s1"))
        assertTrue(rRw.text.contains(""""okW":true"""))
        assertTrue(rRw.text.contains(""""txt":"hi""""))
        assertTrue(rRw.text.contains(""""flowName":"F1""""))
        assertTrue(rRw.text.contains(""""exCount":1"""))
        assertTrue(rRw.text.contains(""""trig":"child-1""""))
        assertTrue(rRw.text.contains(""""okSk":true"""))
        assertTrue(rRw.text.contains(""""skBody":"body""""))
        assertTrue(rRw.text.contains(""""forkedId":"s-fork""""))
    }

    private class FakeHost : PluginHostApi {
        override val workspace: PluginWorkspaceApi = object : PluginWorkspaceApi {
            override suspend fun listWorkEnvs() = listOf(PluginWorkEnvSummary("e1", "demo"))
            override suspend fun listWorkEnvFiles(envId: String, relPath: String) = listOf(PluginWorkEnvFileEntryDto("a.txt", "a.txt", false, 2))
            override suspend fun readWorkEnvText(envId: String, relPath: String) = PluginWorkEnvFileTextDto("hi")
            override suspend fun createWorkEnv(name: String) = PluginWorkEnvSummary("e1", name)
            override suspend fun writeWorkEnvText(envId: String, relPath: String, content: String) = true
            override suspend fun deleteWorkEnvFile(envId: String, relPath: String) = true
            override suspend fun listFlows() = listOf(FlowGraph(id = "f1", name = "F1"))
            override suspend fun getFlow(id: String) = FlowGraph(id = id, name = "F1")
            override suspend fun saveFlow(graph: FlowGraph) = graph.copy(id = "f1")
            override suspend fun deleteFlow(id: String) = true
            override suspend fun listFlowExecutions(sessionId: String) = listOf(PluginFlowExecutionSummary("r1", "f1", "F1", sessionId, "succeeded"))
            override suspend fun listAutomations() = listOf(PluginAutomationTaskDto("a1", "T1"))
            override suspend fun getAutomation(id: String) = PluginAutomationTaskDto(id, "T1")
            override suspend fun upsertAutomation(task: PluginAutomationTaskDto) = task.copy(id = "a1")
            override suspend fun deleteAutomation(id: String) = true
            override suspend fun triggerAutomation(taskId: String, sessionId: String) = "child-1"
            override suspend fun listSkills() = listOf(PluginSkillSummaryDto("my-skill", "desc", 1, true))
            override suspend fun readSkill(name: String, relPath: String) = "body"
            override suspend fun writeSkill(name: String, relPath: String, content: String) = true
            override suspend fun deleteSkill(name: String) = true
            override suspend fun forkSession(sourceSessionId: String) = PluginSessionSummary("s-fork", "Branch", "ast-1")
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
