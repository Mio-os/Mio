package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.automation.AutomationDelivery
import com.mine.minechat.core.model.*
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RuntimeAutomationHistoryTest {
    @Test fun `automation appends one user input after the forked conversation in the model request`() = runTest {
        val f = Fixture(backgroundScope, answers("整理完成"))
        val child = "automation-child"
        val userInput = "整理本轮对话"
        f.sessions.rows[child] = f.sessions.rows.getValue("s").copy(id = child, parentSessionId = "s", sessionType = SessionType.AUTO)
        f.task = AutomationTask("task", "整理", anchorType = "SESSION", anchorId = "s",
            triggers = listOf(AutomationTrigger.Rounds(6)), recipe = AutomationRecipe(userInput, DispatchMode.SILENT))
        f.messages.rows += ChatMessage("fork-user", ChatRole.User, parts("历史提问"))
        f.messages.rows += ChatMessage("fork-reply", ChatRole.Assistant, parts("历史回复"), parentId = "fork-user", finishedAt = 1)
        val result = RuntimeAutomationTurns(f.runtime).submit(AutomationDelivery("run", "task", child, userInput, true))
        assertEquals(AutomationRunStatus.COMPLETED, result.status, result.reason)
        val input = f.messages.rows.single { it.parts == parts(userInput) }
        assertEquals(ChatRole.User, input.role)
        assertEquals("fork-reply", input.parentId)
        assertEquals(input.id, f.messages.rows.single { it.id == result.resultMessageId }.parentId)
        val roles = f.stream.requests.single().messages.filter { it.role in setOf("user", "assistant") }
        assertEquals(listOf("user" to "历史提问", "assistant" to "历史回复", "user" to userInput),
            roles.map { it.role to it.texts.single() })
    }
}
