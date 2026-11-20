package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.prompt.preset.MemoryPresets
import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MemoryScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 会话/全局两路进度互不干扰 + 预设纪律/派发任务的提示词面（2026-11-09 派发统一版：
// 系统纪律已迁内置可编辑预设 MemoryPresets，本处只测播种内容与派发任务文本）。
class MemoryConsolidationTest {

    private fun message(id: String, at: Long) =
        ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text("内容$id")), createdAt = at)

    private val now = 1_000_000_000_000L

    @Test
    fun `只选已完成的人类对话并排除唤醒及未答消息`() {
        val finished = message("human", now)
        val pending = message("pending", now)
        val wake = message("wake", now).copy(source = com.mine.minechat.core.model.MessageSource.SCHEDULE)
        val reply = finished.copy(id = "answer", role = ChatRole.Assistant, parentId = "human", finishedAt = now)
        val chain = listOf(finished, reply, wake, reply.copy(id = "timer", parentId = "wake"), pending)
        assertEquals(listOf(finished, reply), com.mine.minechat.core.domain.consolidation.completedMemoryConversation(chain))
    }

    @Test
    fun `同一条消息两路进度行互不干扰`() = runBlockingTest {
        val dao = FakeMemoryProgressDao()
        val m = listOf(message("m1", now), message("m2", now + 10))
        // 会话路与全局路都整完了 m1
        for (scope in listOf(MemoryScope.session("s1"), MemoryScope.global())) {
            recordProgress(dao, scope, listOf("m1"))
        }

        // 两路各自看：m1 已整理、m2 待整理
        for ((type, id) in listOf("SESSION" to "s1", "GLOBAL" to "")) {
            val consolidated = dao.getConsolidatedMessageIds(type, id)
            assertEquals(listOf("m1"), consolidated)
            val pending = computePendingMessages(m, consolidated.toSet(), now = now + 1000)
            assertEquals(listOf("m2"), pending.map { it.id })
        }
        // 另一会话的键完全独立（没整理过）
        assertEquals(emptyList<String>(), dao.getConsolidatedMessageIds("SESSION", "other"))
    }

    @Test
    fun `同一预设覆盖三层且提示词证据编号对应源消息`() {
        val main = MemoryPresets.createConversation().entries.single { it.identifier == "main" }.content
        for (part in listOf("session", "assistant", "global", "例外", "forget=true", "source")) {
            assertTrue(part in main, part)
        }
        val prompt = MemoryConsolidationPrompts.conversation(listOf(message("m", now)))
        assertTrue("[1] User 内容m" in prompt)
        assertTrue("已有记忆文件" in MemoryConsolidationPrompts.conversation(emptyList()))
    }

    @Test
    fun `超出单批预算时按原序处理所有轮次`() {
        val original = (1..27).map { message(it.toString(), now) }
        val windows = memoryWindows(original)
        assertEquals(listOf(12, 12, 3), windows.map { it.size })
        assertEquals(original, windows.flatten())
    }

}

private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
