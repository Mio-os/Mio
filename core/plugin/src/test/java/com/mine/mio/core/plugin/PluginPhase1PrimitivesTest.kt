package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.SubagentEndContext
import com.mine.mio.core.domain.lifecycle.SubagentStartContext
import com.mine.mio.core.domain.lifecycle.SubagentStartDecision
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnSettledContext
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentTaskInput
import com.mine.mio.core.domain.tool.PluginAgentTaskResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginLlmCompleteInput
import com.mine.mio.core.domain.tool.PluginLlmCompleteResult
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PluginPhase1PrimitivesTest {

    @Test
    fun `js hook executes concurrent Promise-all llmComplete, runTask, reportActivity, opt_in and new events`(@TempDir tempDir: File) = runBlocking {
        val engine = NodeTestJsEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loggedEvents = CopyOnWriteArrayList<String>()
        val hostApi = fakeHostApi(loggedEvents)
        val root = File(tempDir, "plugins")
        val manager = PluginManager(root, jsEngine = engine, hostApiProvider = { hostApi })
        val registry = TurnPipelineRegistry()
        val bridge = PluginAgentHookBridge(manager, registry, scope, engine = engine)
        try {
            val manifest = """
                {
                  "id": "workflow_kit",
                  "name": "Workflow Kit",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks", "llm.complete", "agent.run_task"],
                  "hooks": [
                    { "event": "turn.before", "handler": "on_before", "attachment": "opt_in", "label": "准备并行提取" },
                    { "event": "subagent.start", "handler": "on_sub_start" },
                    { "event": "subagent.end", "handler": "on_sub_end" },
                    { "event": "request.after", "handler": "on_req_after" },
                    { "event": "compact.error", "handler": "on_compact_err" },
                    { "event": "turn.settled", "handler": "on_settled" }
                  ]
                }
            """.trimIndent()
            val script = """
                async function on_before(ctx) {
                  await mio.turn.reportActivity("并行提取 2/2");
                  const [a, b, task] = await Promise.all([
                    mio.llm.complete({ prompt: "alpha" }),
                    mio.llm.complete({ prompt: "beta" }),
                    mio.agent.runTask({ prompt: "summarize" })
                  ]);
                  return { promptAdditions: [a.text + "|" + b.text + "|" + task.text] };
                }
                function on_sub_start(ctx) {
                  if (ctx.title === "blocked_child") return { action: "block", reason: "policy" };
                  return { overrideInputText: "patched:" + ctx.inputText, maxSteps: 5 };
                }
                async function on_sub_end(ctx) {
                  await mio.log.info("sub_end:" + ctx.status + ":" + ctx.resultText);
                }
                async function on_req_after(ctx) {
                  await mio.log.info("req_after:" + ctx.totalTokens);
                }
                async function on_compact_err(ctx) {
                  await mio.log.info("compact_err:" + ctx.error);
                }
                async function on_settled(ctx) {
                  await mio.log.info("settled:" + ctx.terminalState);
                }
            """.trimIndent()
            val stage = File(tempDir, "stage-workflow").apply { mkdirs() }
            File(stage, PluginManager.MANIFEST_FILE).writeText(manifest)
            File(stage, PluginManager.SCRIPT_FILE).writeText(script)
            manager.installFrom(stage, existingToolNames = emptySet(), removeSource = false, confirmHighRisk = true)
            bridge.syncNow()

            val activities = CopyOnWriteArrayList<String>()
            val turnCtx = TurnLifecycleContext(
                runId = "r1",
                sessionId = "s1",
                replyId = "rep1",
                identity = TurnIdentity("s1", "rep1"),
                assistant = Assistant("a1", "Assistant", ""),
                config = SessionConfig(enabledHooks = listOf("workflow_kit:on_before")),
                input = listOf(ChatMessagePart.Text("hi")),
                reportActivity = { act: TurnActivity? -> act?.label?.let(activities::add) },
            )

            // 未启用 opt_in 时不运行 on_before
            val skipped = registry.turnPipeline("s1", "a1", "r1", enabledHooks = emptyList()).runBeforeTurn(turnCtx)
            assertTrue(skipped.promptAdditions.isEmpty())

            // 启用 opt_in 时并发跑 llm.complete + agent.runTask 并上报实时活动
            val outcome = registry.turnPipeline("s1", "a1", "r1", enabledHooks = listOf("workflow_kit:on_before"))
                .runBeforeTurn(turnCtx)
            assertEquals(listOf("llm:alpha|llm:beta|task:summarize"), outcome.promptAdditions)
            assertTrue(activities.contains("准备并行提取") && activities.contains("并行提取 2/2")) {
                "expected label + dynamic reportActivity, got $activities"
            }

            // subagent.start / subagent.end
            val subPipe = registry.subagentPipeline("sub1", "a1")
            val mod = subPipe.runStart(SubagentStartContext("sub1", "s1", "a1", "ok_child", "m1", RunSource.SUBAGENT, listOf(ChatMessagePart.Text("go"))))
            assertEquals("patched:go", (mod.input.single() as ChatMessagePart.Text).content)
            assertEquals(5, mod.maxSteps)
            val blk = subPipe.runStart(SubagentStartContext("sub2", "s1", "a1", "blocked_child", "m1", RunSource.SUBAGENT, listOf(ChatMessagePart.Text("go"))))
            assertEquals("policy", blk.blockedReason)
            subPipe.runEnd(SubagentEndContext("sub1", "s1", "a1", "ok_child", "completed", "done", null, 12L))

            // request.after / compact.error / turn.settled
            val stepBus = registry.stepHookBusFor("s1", "a1", "r1")
            stepBus.notifyRequestAfter(RequestAfterContext(1, "m1", 10, 0, 5, 6, 11, 50L, "s1", "a1", "r1"))
            stepBus.notifyCompactError(CompactErrorContext(1, 10, "ctx_fail", "s1", "a1", "r1"))
            registry.turnPipeline("s1", "a1", "r1").runTurnSettled(TurnSettledContext("s1", "r1", "completed", "a1"))

            assertTrue(loggedEvents.any { it == "sub_end:completed:done" })
            assertTrue(loggedEvents.any { it == "req_after:11" })
            assertTrue(loggedEvents.any { it == "compact_err:ctx_fail" })
            assertTrue(loggedEvents.any { it == "settled:completed" })
        } finally {
            bridge.close()
            scope.cancel()
            engine.close()
        }
    }

    private fun fakeHostApi(logs: MutableList<String>): PluginHostApi = object : PluginHostApi {
        override fun log(pluginId: String, level: String, message: String) {
            logs += message
        }

        override suspend fun llmComplete(pluginId: String, input: PluginLlmCompleteInput): PluginLlmCompleteResult {
            delay(30)
            return PluginLlmCompleteResult(text = "llm:${input.prompt}", modelId = "m1", totalTokens = 10)
        }

        override suspend fun runAgentTask(pluginId: String, input: PluginAgentTaskInput, allowToolInvoke: Boolean): PluginAgentTaskResult {
            delay(30)
            return PluginAgentTaskResult(text = "task:${input.prompt}", steps = 1, modelId = "m1", totalTokens = 20)
        }

        override suspend fun listSessions(assistantId: String?, limit: Int): List<PluginSessionSummary> = emptyList()
        override suspend fun getSession(sessionId: String): PluginSessionSummary? = null
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary = error("unused")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput): PluginSessionSummary = error("unused")
        override suspend fun deleteSession(sessionId: String): Boolean = false
        override suspend fun listAssistants(): List<PluginAssistantSummary> = emptyList()
        override suspend fun getAssistant(assistantId: String): PluginAssistantSummary? = null
        override suspend fun getDefaultAssistant(): PluginAssistantSummary? = null
        override suspend fun getAssistantConfig(assistantId: String): PluginAssistantConfigSummary? = null
        override suspend fun createAssistant(input: PluginCreateAssistantInput): PluginAssistantSummary = error("unused")
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput): PluginAssistantSummary = error("unused")
        override suspend fun deleteAssistant(assistantId: String): Boolean = false
        override suspend fun listModels(): List<PluginModelSummary> = emptyList()
        override suspend fun getDefaultModel(): PluginModelSummary? = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?): List<PluginMessageSummary> = emptyList()
        override suspend fun getMessage(sessionId: String, messageId: String): PluginMessageSummary? = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput): PluginMessageSummary = error("unused")
        override suspend fun deleteMessage(sessionId: String, messageId: String): Boolean = false
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult = error("unused")
        override suspend fun stopAgent(sessionId: String): Boolean = false
        override suspend fun agentStatus(sessionId: String): PluginAgentStatus = PluginAgentStatus(false)
    }
}
