package com.mine.mio.core.runtime

import com.mine.mio.core.domain.automation.AutomationDelivery
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.model.*
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RuntimeAutomationHistoryTest {
    @Test fun silentAutomationChildKeepsFollowUpReplyInChild() = runTest {
        val f = Fixture(backgroundScope, answers("后续回复"))
        val child = "automation-child"
        f.sessions.rows[child] = f.sessions.rows.getValue("s").copy(id = child, parentSessionId = "s",
            sessionType = SessionType.SUBAGENT, dispatchedByAutomation = true)
        val run = f.commands.submitExternal(child, parts("继续"))
        assertEquals(AgentRunView.State.COMPLETED, f.queries.awaitRun(run)?.state)
        testScheduler.runCurrent()
        assertEquals(0, f.runtime.kernel.runs().count { it.sessionId == "s" })
        assertEquals(0, f.runtime.kernel.inboxFor("s").pending.value.size)
    }

    @Test fun `automation appends one user input after the forked conversation in the model request`() = runTest {
        val f = Fixture(backgroundScope, answers("整理完成"))
        val child = "automation-child"
        val userInput = "整理本轮对话"
        f.sessions.rows[child] = f.sessions.rows.getValue("s").copy(id = child, parentSessionId = "s", sessionType = SessionType.SUBAGENT)
        f.task = AutomationTask("task", "整理", anchorType = "SESSION", anchorId = "s",
            enabled = false, triggers = listOf(AutomationTrigger.Rounds(6)), recipe = AutomationRecipe(userInput, DispatchMode.SILENT))
        f.messages.rows += ChatMessage("fork-user", ChatRole.User, parts("历史提问"), slotId = "fork-user", slotOrder = 10_000L)
        f.messages.rows += ChatMessage("fork-reply", ChatRole.Assistant, parts("历史回复"), slotId = "fork-reply", slotOrder = 20_000L, finishedAt = 1)
        val result = RuntimeAutomationTurns(f.runtime).submit(AutomationDelivery("run", "task", child, userInput, useFrozenConfig = true, manual = true))
        assertEquals(AutomationRunStatus.COMPLETED, result.status, result.reason)
        testScheduler.runCurrent()
        assertEquals(0, f.runtime.kernel.runs().count { it.sessionId == "s" })
        assertEquals(0, f.runtime.kernel.inboxFor("s").pending.value.size)
        val input = f.messages.rows.single { it.parts == parts(userInput) }
        val reply = f.messages.rows.single { it.id == result.resultMessageId }
        assertEquals(ChatRole.User, input.role)
        assertEquals(listOf("fork-user", "fork-reply", input.id, reply.id), f.messages.rows.map { it.id })
        val roles = f.stream.requests.single().messages.filter { it.role in setOf("user", "assistant") }
        assertEquals(listOf("user" to "历史提问", "assistant" to "历史回复", "user" to userInput),
            roles.map { it.role to it.texts.single() })
    }
}
