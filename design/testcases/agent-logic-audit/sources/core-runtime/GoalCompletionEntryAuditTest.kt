package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.tool.GOAL_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.*
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GoalCompletionEntryAuditTest {
    @Test
    fun `FREE ordinary send remains a positive goal continuation control`() = runTest {
        val f = fixture(backgroundScope, listOf(goalCall()) + answers("unfinished", "continued"), RunMode.FREE)
        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("finish work"), "first", null))
            as SendChatResult.Accepted
        assertEquals(AgentRunView.State.COMPLETED, f.queries.awaitRun(first.runId)?.state)
        testScheduler.runCurrent()
        assertEquals(1, f.runtime.kernel.runs().count { it.source == RunSource.GOAL })
    }

    @Test
    fun `FLOW completion drives a goal set by its main node`() = runTest {
        val f = fixture(backgroundScope, listOf(goalCall()) + answers("unfinished", "continued"), RunMode.FLOW)
        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("finish work"), "first", null))
            as SendChatResult.Accepted
        assertEquals(AgentRunView.State.COMPLETED, f.queries.awaitRun(first.runId)?.state)
        testScheduler.runCurrent()
        assertNotNull(f.runtime.kernel.goalFor("s").context("s"), "The tool retained real run authority")
        assertEquals(1, f.runtime.kernel.runs().count { it.source == RunSource.GOAL },
            "The FLOW terminal path must drive the active goal after its final reply commits")
    }

    @Test
    fun `assistant regeneration drives a goal set during regeneration`() = runTest {
        val f = fixture(backgroundScope, answers("original") + listOf(goalCall()) +
            answers("unfinished", "continued"), RunMode.FREE)
        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("finish work"), "first", null))
            as SendChatResult.Accepted
        val original = checkNotNull(f.queries.awaitRun(first.runId)?.resultMessageId)
        val retry = checkNotNull(f.commands.regenerate("s", original, "retry"))
        assertEquals(AgentRunView.State.COMPLETED, f.queries.awaitRun(retry)?.state)
        testScheduler.runCurrent()
        assertNotNull(f.runtime.kernel.goalFor("s").context("s"), "The tool retained real run authority")
        assertEquals(1, f.runtime.kernel.runs().count { it.source == RunSource.GOAL },
            "The regeneration terminal path must drive the active goal after its reply commits")
    }

    private fun fixture(scope: CoroutineScope, scripts: List<List<ChatStreamEvent>>, mode: RunMode): Fixture {
        val declaration = object : Tool {
            override val definition = ToolDefinition("goal_set", "Set a goal", JsonObject(emptyMap()),
                ToolSource.LOCAL, GOAL_TOOL_ID)
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("Use dispatcher")
        }
        lateinit var f: Fixture
        f = Fixture(scope, scripts, tools = listOf(declaration)) { name, identity ->
            check(name == "goal_set")
            // The real GoalSetTool's state mutation, using the production identity and GoalAccess.
            f.runtime.kernel.goalFor(identity.sessionId).set(identity.sessionId,
                Goal("Finish work", maxTurns = 1), identity.context.continuation())
            ToolResultContent("Goal set; this unfinished task will continue after the current turn.")
        }
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(
            chatModelId = "m", runMode = mode, flowId = "g", localTools = listOf(GOAL_TOOL_ID)))
        return f
    }

    private fun goalCall() = listOf(
        ChatStreamEvent.ToolCalls(listOf(ToolCall("set-goal", "goal_set",
            buildJsonObject { put("text", "Finish work"); put("max_turns", 1) }))),
        ChatStreamEvent.Done(),
    )
}
