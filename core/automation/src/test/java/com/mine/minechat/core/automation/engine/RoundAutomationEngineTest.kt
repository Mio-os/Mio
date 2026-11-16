package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.isSupportedSetup
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RoundAutomationEngineTest {
    private val task = AutomationTask(
        id = "task", title = "查资料", prompt = "", anchorType = "GLOBAL", anchorId = "",
        createdAt = 10, execution = ExecutionKind.INJECT, triggers = listOf(AutomationTrigger.Rounds(2)),
        position = AutomationPosition.BEFORE_REPLY,
    )

    @Test
    fun `a pending or programmatic turn does not count and regeneration retains the user's ordinal`() {
        val first = user("first", 11)
        val scheduled = user("scheduled", 12, MessageSource.SCHEDULE)
        val next = user("next", 13)
        assertFalse(task.matchesRound(listOf(first, next), includesInput = true))
        assertFalse(task.matchesRound(listOf(scheduled, reply(scheduled), next), includesInput = true))
        val completed = listOf(first, reply(first))
        assertTrue(task.matchesRound(completed, includesInput = false))
        assertTrue(task.matchesRound(completed + next, includesInput = true))
        assertFalse(task.matchesRound(completed + user("next", 9), includesInput = true))
    }

    @Test
    fun `timed injection has no current reply, and timed child returns require a session`() {
        val time = listOf(AutomationTrigger.Every(60))
        assertFalse(task.copy(triggers = time).isSupportedSetup())
        val child = task.copy(execution = ExecutionKind.CHILD, triggers = time)
        assertFalse(child.isSupportedSetup())
        assertTrue(child.copy(returnResult = false).isSupportedSetup())
        assertTrue(child.copy(anchorType = "SESSION", anchorId = "book").isSupportedSetup())
    }

    @Test
    fun `memory uses the configured lane while preserving consolidation defaults`() {
        val memory = task.copy(
            action = AutomationAction.MEMORY_CONSOLIDATE,
            execution = ExecutionKind.CHILD,
            position = AutomationPosition.AFTER_REPLY,
            returnResult = false,
        )
        assertTrue(memory.usesMemoryRunner())
        assertFalse(memory.runsInsideReply())

        val before = memory.copy(position = AutomationPosition.BEFORE_REPLY)
        assertTrue(before.usesMemoryRunner())
        assertTrue(before.runsInsideReply())

        val returning = memory.copy(returnResult = true)
        assertFalse(returning.usesMemoryRunner())
        assertTrue(returning.runsInsideReply())

        val injected = memory.copy(execution = ExecutionKind.INJECT)
        assertFalse(injected.usesMemoryRunner())
        assertTrue(injected.runsInsideReply())

        val delivered = memory.copy(execution = ExecutionKind.DELIVER)
        assertFalse(delivered.usesMemoryRunner())
        assertFalse(delivered.runsInsideReply())
    }

    private fun user(id: String, time: Long, source: String = MessageSource.USER) =
        ChatMessage(id, ChatRole.User, emptyList(), source = source, createdAt = time)

    private fun reply(user: ChatMessage) =
        ChatMessage("reply-${user.id}", ChatRole.Assistant, emptyList(), parentId = user.id, finishedAt = user.createdAt)
}
