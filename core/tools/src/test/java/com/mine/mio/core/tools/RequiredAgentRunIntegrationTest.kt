package com.mine.mio.core.tools

import com.mine.mio.core.agent.AgentInbox
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.SendTurnPipeline
import com.mine.mio.core.agent.orchestrate.SubagentTurnRunner
import com.mine.mio.core.agent.orchestrate.TurnPipelines
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.*
import com.mine.mio.core.tools.local.AgentRunTool
import com.mine.mio.core.tools.local.AgentToolDeps
import com.mine.mio.core.tools.local.FakeSelectionStore
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RequiredAgentRunIntegrationTest {
    @Test
    fun `必需子执行的实际run结算唤醒等待中的父模型`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.sessions.add(f.sessions.byId.getValue("s").copy(config = f.config.copy(localTools = listOf(AGENT_TOOL_ID))))
        f.models.add(ModelInfo(id = "child", name = "child", wireId = "child-wire", providerId = "p"))
        val turns = object : SessionTurnService {
            override fun startExecution(request: SessionTurnRequest) =
                f.kernel.tryStartIfIdle(TurnRequest.Subagent(request.sessionId, request))?.value
            override fun isRunning(sessionId: String) = f.kernel.observe(sessionId).value.isBusy

            override fun cancel(sessionId: String) { f.kernel.cancelSession(sessionId) }
        }
        val agent = AgentRunTool(AgentToolDeps(f.models, f.providers, f.stream,
            ChatSelection(FakeSelectionStore(), f.sessions), f.sessions, f.assistants, turns = turns))
        val catalog = object : ToolCatalog {
            override fun all() = listOf(agent)
            override fun findByName(name: String) = agent.takeIf { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        var requiredId: String? = null
        val observeDispatch = object : AgentHook {
            override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? {
                requiredId = result.requiredReceiptId
                return null
            }
        }
        val dispatcher = ToolDispatcherImpl(catalog, AgentHookBus(listOf(observeDispatch)))
        val reveal = ToolRevealRegistry()
        val parentRunner = ChatGenerationRunner(f.models, f.providers, f.stream, catalog, dispatcher, f.desc, f.mcp,
            reveal, f.assembler, ToolLoopCompactor(ContextCompressor(f.models, f.providers, f.stream), f.settings),
            inboxFor = { AgentInbox(f.kernel.inboxFor(it)) })
        val children = mutableListOf<ChatMessage>()
        val childRunner = SubagentTurnRunner(f.models, f.providers, f.stream, lazyOf(catalog), lazyOf(dispatcher),
            f.desc, f.mcp, reveal, f.assembler, childMessages(children), f.sessions, f.resolver, f.settings,
            postReceipt = f.kernel::postSubagentReceipt)
        val send = SendTurnPipeline(f.sessions, f.resolver, f.models, f.messages, null, f.presenter, { parentRunner },
            { UUID.randomUUID().toString() }, {}, { it.message.orEmpty() })
        f.kernel.executor = TurnPipelines(send, { _, _, _, _, _, _ -> error("Unexpected FLOW") },
            { childRunner }, { parentRunner }, f.presenter, f.sessions, f.resolver, f.messages, {},
            { it.message.orEmpty() }, { _, message -> error(message) })

        val releaseChild = CompletableDeferred<Unit>()
        val parentRequests = mutableListOf<ChatStreamRequest>()
        val childBody = "纵向验证的子执行结果"
        f.stream.reply = { request, _ ->
            if (request.modelId == "child-wire") {
                releaseChild.await()
                answer(childBody)
            } else {
                parentRequests += request
                when (parentRequests.size) {
                    1 -> listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("call", "agent_run", buildJsonObject {
                        put("task", "委派任务")
                        put("model_id", "child")
                        put("require_result", true)
                    }))), ChatStreamEvent.Done())
                    2 -> answer("先给进度")
                    3 -> answer("汇总完毕")
                    else -> error("Unexpected parent request")
                }
            }
        }
        val parent = f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("等待结果")), context = RunContext.user("s")))
        runCurrent()
        val child = f.kernel.runs().single { it.source == RunSource.SUBAGENT }
        assertNotEquals(child.sessionId, child.runId.value)
        assertEquals(SubagentSettlement.receiptId(child.sessionId, child.runId.value), requiredId)
        val offered = parentRequests.first().tools.single { it.name == "agent_run" }
        assertTrue("require_result" in offered.inputSchema.getValue("properties").jsonObject)
        assertEquals(parent, f.kernel.observe("s").value.activeRunId)
        assertEquals(2, parentRequests.size)
        assertTrue(parentRequests.none { request -> request.messages.flatMap { it.texts }.any { childBody in it } })

        releaseChild.complete(Unit)
        runCurrent()
        assertEquals(3, parentRequests.size)
        val report = parentRequests.last().messages.last().texts.single()
        assertTrue(childBody in report && child.sessionId in report)
        assertEquals(childBody, children.last().parts.filterIsInstance<ChatMessagePart.Text>().single().content)
        val reportCard = f.rows.single { it.source == MessageSource.SUBAGENT }
        assertEquals(listOf(ChatMessagePart.Text(report)), reportCard.parts)
        assertEquals(ReceiptPlacement.SAME_RUN, reportCard.receiptPlacement)
        assertEquals(setOf(child.runId, parent), f.kernel.runs().map { it.runId }.toSet())
        assertTrue(f.kernel.runs().all { it.state == RunState.COMPLETED })
    }

    private fun answer(text: String) = listOf(ChatStreamEvent.TextDelta(text), ChatStreamEvent.Done())

    // 子会话单独存历史，父请求只能通过内核投递读到子报告。
    private fun childMessages(rows: MutableList<ChatMessage>) = stub<MessageRepository> { name, args ->
        when (name) {
            "getTimeline" -> SessionTimeline(rows.toList(), emptyMap())
            "appendUser", "appendAssistant" -> {
                val user = name == "appendUser"
                val parts = (args[2] as List<*>).filterIsInstance<ChatMessagePart>()
                val nextOrder = (rows.maxOfOrNull { it.slotOrder } ?: 0L) + 10_000L
                ChatMessage(args[1] as String, if (user) ChatRole.User else ChatRole.Assistant, parts,
                    slotId = args[1] as String, slotOrder = nextOrder).also(rows::add)
            }
            "persistAssistantCheckpoint" -> Unit
            else -> error("Unexpected child message method: $name")
        }
    }
}
