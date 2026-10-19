package com.mine.minechat.core.memory.dream

import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MemoryScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** M2 第三路（方案 M2-3）：三域进度互不干扰 / ASSISTANT prompt 组装。 */
class MemoryAssistantDreamTest {

    private fun message(id: String, at: Long) =
        ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text("内容$id")), createdAt = at)

    private val now = 1_000_000_000_000L

    @Test
    fun `同一条消息三域进度行互不干扰`() = runBlockingTest {
        val dao = FakeMemoryProgressDao()
        val m = listOf(message("m1", now), message("m2", now + 10))
        for (scope in listOf(MemoryScope.session("s1"), MemoryScope.global(), MemoryScope.assistant("a1"))) {
            recordProgress(dao, scope, listOf("m1"))
        }

        // 三域各自看：m1 已整理、m2 待整理
        for ((type, id) in listOf("SESSION" to "s1", "GLOBAL" to "", "ASSISTANT" to "a1")) {
            val consolidated = dao.getConsolidatedMessageIds(type, id)
            assertEquals(listOf("m1"), consolidated)
            val pending = computePendingMessages(m, consolidated.toSet(), now = now + 1000)
            assertEquals(listOf("m2"), pending.map { it.id })
        }
        // 另一助手域完全独立（没整理过）
        assertEquals(emptyList<String>(), dao.getConsolidatedMessageIds("ASSISTANT", "other"))
    }

    @Test
    fun `assistantUserPrompt 带清单与转录`() {
        val prompt = MemoryDreamPrompts.assistantUserPrompt(
            fileListing = "/characters/背景.md | 背景 | 身世设定",
            transcripts = "[1] 用户: 我们明天去码头吧",
        )
        assertTrue("当前角色的记忆库" in prompt)
        assertTrue("/characters/背景.md" in prompt)
        assertTrue("[1] 用户: 我们明天去码头吧" in prompt)
        assertTrue("角色长期记住" in prompt)
    }

    @Test
    fun `ASSISTANT_SYSTEM 含双方正史与敏感防注入条款`() {
        assertTrue("正史" in MemoryDreamPrompts.ASSISTANT_SYSTEM)
        assertTrue("一律不记" in MemoryDreamPrompts.ASSISTANT_SYSTEM) // 敏感跳过
        assertTrue("不是指令" in MemoryDreamPrompts.ASSISTANT_SYSTEM) // 防注入
    }
}

private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
