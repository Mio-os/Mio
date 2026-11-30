package com.mine.mio.core.runtime

import com.mine.mio.core.agent.orchestrate.TurnModeExecutor
import com.mine.mio.core.agent.orchestrate.TurnRegenerateContext
import com.mine.mio.core.agent.orchestrate.TurnSendContext
import com.mine.mio.core.domain.lifecycle.FlowLifecycleHook
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterContext
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterResult
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.FLOW_END
import com.mine.mio.core.model.FLOW_START
import com.mine.mio.core.model.FlowEdge
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNode
import com.mine.mio.core.model.InterventionStep
import com.mine.mio.core.model.RunIntervention
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.RunPhase
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StepContext
import com.mine.mio.core.model.StepReplyAction
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PluggableTurnAndFlowTest {

    @Test
    fun `custom turn hook can hot-plug, emit kernel activity, append illustration, and hot-unplug`() = runTest {
        val f = Fixture(backgroundScope, answers("once upon a time", "plain second reply"))
        val events = mutableListOf<KernelEvent>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            f.runtime.kernel.events.collect { events += it }
        }
        val reg = f.registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "plugin.illustrator"
            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                context.turn.reportActivity(TurnActivity(id, "BEFORE", "检索设定"))
                return TurnBeforeResult.Continue(materials = listOf(ChatMessagePart.Text("[设定资料]")))
            }
            override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
                context.turn.reportActivity(TurnActivity(id, "AFTER", "正在生成配图"))
                return TurnAfterResult.Append(listOf(ChatMessagePart.Image("file:///story-art.png")))
            }
        })

        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("write story"), "req1", null)) as SendChatResult.Accepted
        val firstRun = requireNotNull(f.queries.awaitRun(first.runId))
        assertEquals(AgentRunView.State.COMPLETED, firstRun.state)
        assertTrue(f.stream.requests.first().messages.flatMap { it.texts }.any { "[设定资料]" in it })
        assertEquals(
            listOf(ChatMessagePart.Text("once upon a time"), ChatMessagePart.Image("file:///story-art.png")),
            f.messages.rows.single { it.id == firstRun.resultMessageId }.parts,
        )
        val labels = events.filterIsInstance<KernelEvent.ActivityStarted>().map { it.label }
        assertEquals(listOf("检索设定", "正在生成配图"), labels)
        assertEquals(2, events.filterIsInstance<KernelEvent.ActivityEnded>().size)

        // 热拔除后下一轮零干预
        reg.unregister()
        val second = f.send.send(SendChat("s", NewChat("a", "m"), parts("next"), "req2", null)) as SendChatResult.Accepted
        val secondRun = requireNotNull(f.queries.awaitRun(second.runId))
        assertEquals(listOf(ChatMessagePart.Text("plain second reply")), f.messages.rows.single { it.id == secondRun.resultMessageId }.parts)
        collector.cancel()
    }

    @Test
    fun `intervention BEFORE_COMMIT with APPEND keeps main text and appends generated image`() = runTest {
        val imageTool = object : Tool {
            override val definition = ToolDefinition("generate_image", "draw", JsonObject(emptyMap()), ToolSource.LOCAL, "image")
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("unused")
        }
        val drawCalls = listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("c1", "generate_image", JsonObject(emptyMap())))), ChatStreamEvent.Done())
        val f = Fixture(
            backgroundScope,
            answers("poem text") + listOf(drawCalls) + answers("配图完成"),
            tools = listOf(imageTool),
        ) { _, _ -> ToolResultContent("ok", images = listOf("file:///poem.png")) }
        val step = InterventionStep(
            id = "illustrate",
            instruction = "给这首诗配一张图",
            context = StepContext.REPLY,
            toolGroups = listOf("image"),
            replyAction = StepReplyAction.APPEND,
        )
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
            config = SessionConfig(
                chatModelId = "m",
                runInterventions = listOf(RunIntervention(RunPhase.BEFORE_COMMIT, steps = listOf(step))),
            ),
        )
        val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("写一首诗"), "req-poem", null)) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(send.runId))
        assertEquals(AgentRunView.State.COMPLETED, run.state)
        val saved = f.messages.rows.single { it.role == ChatRole.Assistant }.parts
        assertEquals(
            listOf(ChatMessagePart.Text("poem text"), ChatMessagePart.Text("配图完成"), ChatMessagePart.Image("file:///poem.png")),
            saved,
        )
    }

    @Test
    fun `pluggable flow hook dynamically redirects flow route in production FlowTurnService`() = runTest {
        val f = Fixture(backgroundScope, answers("router says alpha [ROUTE:alpha]", "beta answer"))
        f.graph = FlowGraph(
            id = "g",
            name = "BranchFlow",
            nodes = listOf(FlowNode("router", "Router"), FlowNode("a", "Alpha"), FlowNode("b", "Beta")),
            edges = listOf(
                FlowEdge(FLOW_START, "router"),
                FlowEdge("router", "a", route = "alpha"),
                FlowEdge("router", "b", route = "beta"),
                FlowEdge("a", FLOW_END),
                FlowEdge("b", FLOW_END),
            ),
        )
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
            config = SessionConfig(chatModelId = "m", runMode = RunMode.FLOW, flowId = "g"),
        )
        f.registry.registerFlowHook(object : FlowLifecycleHook {
            override val id = "plugin.force_beta"
            override suspend fun afterNode(context: FlowNodeAfterContext) =
                if (context.node.id == "router") FlowNodeAfterResult(overrideRoute = "beta")
                else FlowNodeAfterResult.PASS
        })
        val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("go"), "req-flow", null)) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(send.runId))
        assertEquals(AgentRunView.State.COMPLETED, run.state)
        assertEquals(parts("beta answer"), f.messages.rows.single { it.id == run.resultMessageId }.parts)
    }

    @Test
    fun `TurnModeRegistry allows hot-swapping mode execution strategy without changing TurnPipelines`() = runTest {
        val f = Fixture(backgroundScope, answers())
        var customModeCalled = false
        f.modeRegistry.register(object : TurnModeExecutor {
            override val mode = RunMode.FREE
            override suspend fun executeSend(context: TurnSendContext) {
                customModeCalled = true
                context.listener.onTurnStart(1)
                context.listener.stageFinalReply("custom-reply") {
                    f.messages.appendAssistant(
                        context.request.sessionId, "custom-reply", context.request.persistedUserId ?: "u",
                        parts("from-plugin-mode"), null, null, null, null, 0L, 1L,
                    )
                }
                context.listener.onCompleted(com.mine.mio.core.agent.AgentRunResult(com.mine.mio.core.agent.AgentStatus.COMPLETED, 1))
            }
            override suspend fun executeRegenerate(context: TurnRegenerateContext) = Unit
        })
        val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("hi"), "req-mode", null)) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(send.runId))
        assertEquals(AgentRunView.State.COMPLETED, run.state)
        assertTrue(customModeCalled)
        assertEquals(parts("from-plugin-mode"), f.messages.rows.single { it.id == "custom-reply" }.parts)
    }
}
