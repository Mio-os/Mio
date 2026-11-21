package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.domain.prompt.preset.MemoryPresets
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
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
        assertEquals(listOf(finished, reply), ChainWindow.completedUserTurns(chain))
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
