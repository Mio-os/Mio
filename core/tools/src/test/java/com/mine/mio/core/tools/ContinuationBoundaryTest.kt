package com.mine.mio.core.tools

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.domain.harness.GoalContinuationHost
import com.mine.mio.core.domain.harness.GoalRoundDriverPlugin
import com.mine.mio.core.model.*
import com.mine.mio.core.tools.local.SearchToolsTool
import com.mine.mio.core.tools.local.SubagentRunStore
import com.mine.mio.core.tools.local.AgentSendTool
import com.mine.mio.core.tools.local.AgentToolDeps
import com.mine.mio.core.tools.local.FakeSelectionStore
import com.mine.mio.core.tools.local.FakeTurnService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuationBoundaryTest {
    @Test
    fun `a trusted steer changes a compatible detached segment before preparing the next request`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.full().use {
            f.stream.reply = { _, n -> when (n) {
                1 -> {
                    val parts = listOf(ChatMessagePart.Text("user takes over"))
                    f.kernel.inboxFor("s").offerSteer(com.mine.mio.core.agent.pendingInputMessage(parts), "steer", parts,
                        context = RunContext.user("s"))
                    answer()
                }
                2 -> call("agent_run")
                else -> answer()
            } }
            f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("job")), RunSource.JOB))
            runCurrent()
            assertEquals(1, f.kernel.runs().size)
            assertFalse(f.stream.requests.first().tools.any { it.name == "agent_run" })
            assertTrue(f.stream.requests[1].tools.any { it.name == "agent_run" })
            assertEquals(RunSource.USER, f.callContexts.single().runSource)
            assertEquals(SessionPermission.FULL, f.callContexts.single().permission)
        }
    }

    @Test
    fun `resuming an existing child cannot carry a wider or different workspace into the task`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        val turns = FakeTurnService()
        f.sessions.add(ChatSession("child", "child", assistantId = "a", parentSessionId = "s",
            sessionType = SessionType.SUBAGENT, depth = 1, config = f.config.copy(workenvId = "old")))
        val deps = AgentToolDeps(f.models, f.providers, f.stream,
            com.mine.mio.core.domain.ChatSelection(FakeSelectionStore(), f.sessions), f.sessions, f.assistants, turns = turns)
        val tool = AgentSendTool(deps)
        val args = buildJsonObject { put("agent_id", "child"); put("message", "continue") }
        val result = tool.invoke(args, ToolCallContext(tool, tool.definition.name, args, "s",
            context = RunContext.user("s").copy(overrideConfig = f.config.copy(workenvId = "current"))))
        assertTrue(result.isError)
        assertTrue(result.text.startsWith("RESOURCE_CHANGED"))
        assertTrue(turns.requests.isEmpty())
    }

    @Test
    fun `detaching the actual approval host cancels its question waiters`() = runTest {
        lateinit var f: ContinuationRuntimeFixture
        val bus = QuestionBusImpl { owner -> f.permissions.hasInteractionHost(owner) }
        f = ContinuationRuntimeFixture(backgroundScope, bus)
        val host = f.full()
        val waiting = async { runCatching { bus.ask(PendingQuestion("q", "choose", emptyList(), false, 0,
            sessionId = "s", rootSessionId = "s")) } }
        runCurrent()
        assertEquals(1, bus.pending.value.size)
        host.close()
        assertTrue(waiting.await().exceptionOrNull() is InteractionUnavailableException)
        assertTrue(bus.pending.value.isEmpty())
    }

    @Test
    fun `goal retains interactive owner while scheduled and forged USER calls do not`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.full().use {
            val context = RunContext.user("s").continuation()
            f.kernel.goalFor("s").set("s", Goal("finish"), context)
            val host = object : GoalContinuationHost {
                override fun isSendHeld(sessionId: String) = f.kernel.isSendHeld(sessionId)
                override fun goalFor(sessionId: String) = f.kernel.goalFor(sessionId)
                override fun submitGoalTurn(sessionId: String, parts: List<ChatMessagePart>, context: RunContext): Boolean {
                    f.kernel.submit(TurnRequest.Send(sessionId, parts, RunSource.GOAL, context = context))
                    return true
                }
            }
            GoalRoundDriverPlugin.checkAndAdvance(host, "s")
            runCurrent()
            assertTrue(f.stream.requests.single().tools.any { it.name == "agent_run" })
            for (source in listOf(RunSource.SCHEDULE, RunSource.JOB, RunSource.MEMORY, RunSource.EXTERNAL, RunSource.USER)) {
                f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("external")), source))
                runCurrent()
                assertFalse(f.stream.requests.last().tools.any { it.name == "agent_run" }, source.name)
            }
        }
    }

    @Test
    fun `revoking permission before a continuation removes writes and never invokes the body`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.full().use {
            val context = RunContext.user("s").continuation()
            f.permissions.requestChange("s", SessionPermission.PLAN)
            f.stream.reply = { _, n -> if (n == 1) call("todo_write") else answer() }
            f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("receipt")), RunSource.SUBAGENT, context = context))
            runCurrent()
            assertTrue(f.stream.requests.first().tools.isEmpty())
            assertTrue(f.called.isEmpty())
        }
    }

    @Test
    fun `steer switches the reply and user anchors before the next tool batch`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.full().use {
            f.stream.reply = { _, n -> when (n) {
                1 -> {
                    val parts = listOf(ChatMessagePart.Text("new instruction"))
                    f.kernel.inboxFor("s").offerSteer(com.mine.mio.core.agent.pendingInputMessage(parts), "steer", parts,
                        context = RunContext.user("s"))
                    f.sessions.byId["s"] = f.sessions.byId.getValue("s").copy(
                        config = f.config.copy(knowledgeBaseId = "current-config"))
                    call("todo_write")
                }
                2 -> call("agent_run")
                else -> answer()
            } }
            f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("old instruction")), context = RunContext.user("s")))
            runCurrent()
            assertEquals(listOf("todo_write", "agent_run"), f.called)
            val (old, current) = f.callContexts
            assertNotEquals(old.replyId, current.replyId)
            assertEquals("current-config", current.workspaceConfig?.knowledgeBaseId)
            assertEquals(f.rows.last { it.role == ChatRole.User }.id,
                f.rows.last { it.role == ChatRole.Assistant }.parentId)
            assertEquals(f.rows.last { it.role == ChatRole.Assistant }.id, current.replyId)
            assertNotEquals(old.context.authority?.chainId, current.context.authority?.chainId)
        }
    }

    @Test
    fun `steer exits an independent override before acquiring main permissions`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.full().use {
            f.stream.reply = { _, n -> when (n) {
                1 -> {
                    val parts = listOf(ChatMessagePart.Text("take over"))
                    f.kernel.inboxFor("s").offerSteer(com.mine.mio.core.agent.pendingInputMessage(parts), "steer", parts,
                        context = RunContext.user("s"))
                    answer()
                }
                2 -> call("agent_run")
                else -> answer()
            } }
            f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("scheduled")), RunSource.SCHEDULE,
                context = RunContext(overrideConfig = f.config.copy(workenvId = "independent", localTools = emptyList()))))
            runCurrent()
            assertEquals(2, f.kernel.runs().size)
            assertTrue(f.stream.requests.first().tools.isEmpty())
            assertEquals("", f.callContexts.single().workspaceConfig?.workenvId)
            assertEquals(RunSource.USER, f.callContexts.single().runSource)
        }
    }

    @Test
    fun `a child inherits actual effective configuration rather than the stored parent workspace`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        val override = f.config.copy(workenvId = "automation", workspaceBindingId = "binding", localTools = listOf("todo"))
        SubagentRunStore(f.sessions, f.assistants).openChild("child", "s", "a", "m", "child", "work", "reply", override)
        val child = checkNotNull(f.sessions.getById("child"))
        assertEquals("automation", child.config?.workenvId)
        assertEquals("binding", child.config?.workspaceBindingId)
        assertEquals(listOf("todo"), child.config?.localTools)
        assertEquals("reply", child.originMessageId)
    }

    @Test
    fun `search does not promise tools which declarations cannot offer`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        val search = SearchToolsTool(lazyOf(f.catalog), f.mcp, f.desc, ToolRevealRegistry(), f.permissions)
        val args = buildJsonObject { put("query", "agent_run") }
        val call = ToolCallContext(search, search.definition.name, args, "s")
        assertTrue(search.invoke(args, call).text.contains("没有匹配"))
        f.full().use {
            assertTrue(search.invoke(args, call.copy(context = RunContext.user("s"))).text.contains("agent_run"))
        }
    }

    @Test
    fun `missing automation configuration never falls back to the main task`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.kernel.postSubagentReceipt(AgentEvent("child", "s", AgentEvent.Kind.FINISHED, "retained result",
            AgentEvent.Source.SUBAGENT, context = RunContext(overrideConfig = f.config, automationTaskId = "deleted")), "execution")
        runCurrent()
        assertTrue(f.stream.requests.isEmpty())
        assertEquals("retained result", (f.rows.single().parts.single() as ChatMessagePart.Text).content)
        assertTrue(f.kernel.inboxFor("s").pending.value.isEmpty())
    }

    @Test
    fun `task bookkeeping is a guarded write and remains prohibited in plan`() {
        for (name in listOf("todo_write", "goal_complete")) {
            val tool = ToolDefinition(name, "", JsonObject(emptyMap()), ToolSource.LOCAL, access = ToolAccess.WRITE)
            assertEquals(ToolAccess.WRITE, SessionToolPolicy.access(tool))
            assertEquals(ToolAdmission.ALLOW, SessionToolPolicy.decide(SessionPermission.GUARDED, tool))
            assertEquals(ToolAdmission.DENY, SessionToolPolicy.decide(SessionPermission.PLAN, tool))
        }
    }
}

internal suspend fun ContinuationRuntimeFixture.full(): AutoCloseable {
    val host = permissions.attachApprovalHost("s")
    permissions.requestChange("s", SessionPermission.FULL)
    permissions.confirmChange("s", requireNotNull(permissions.observe("s").first().challengeId))
    return host
}

private fun answer() = listOf(ChatStreamEvent.TextDelta("done"), ChatStreamEvent.Done())
private fun call(name: String) = listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("call-$name", name,
    if (name == "todo_write") Json.parseToJsonElement("""{"items":[]}""") as JsonObject else JsonObject(emptyMap())))), ChatStreamEvent.Done())
