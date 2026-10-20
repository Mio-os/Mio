package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MemoryScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** M3 两路（方案 §1 M3-2）：会话/全局两键进度互不干扰 + 两套 prompt 组装。 */
class MemoryConsolidationTest {

    private fun message(id: String, at: Long) =
        ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text("内容$id")), createdAt = at)

    private val now = 1_000_000_000_000L

    @Test
    fun `同一条消息两路进度行互不干扰`() = runBlockingTest {
        val dao = FakeMemoryProgressDao()
        val m = listOf(message("m1", now), message("m2", now + 10))
        // 会话路整完了 m1（卡+角色库双产物同批）；全局路也整完了 m1（用户事实/世界事件）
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
    fun `conversationUserPrompt 带会话桶与角色桶清单基线`() {
        val prompt = MemoryConsolidationPrompts.conversationUserPrompt(
            sessionListing = "/notes/本局.md | 本局 | 约定与现场",
            assistantListing = "/characters/背景.md | 背景 | 身世设定",
            transcripts = "[1] 用户: 我们明天去码头吧",
        )
        assertTrue("当前会话的记忆" in prompt)
        assertTrue("/notes/本局.md" in prompt)
        assertTrue("当前角色的记忆" in prompt)
        assertTrue("/characters/背景.md" in prompt)
        assertTrue("[1] 用户: 我们明天去码头吧" in prompt)
        assertTrue("会话记忆" in prompt) // 双桶指令
        assertTrue("角色记忆" in prompt)
    }

    @Test
    fun `CONVERSATION_SYSTEM 含双桶纪律与敏感防注入条款`() {
        assertTrue("scope=\"session\"" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM) // 会话桶
        assertTrue("正史" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM)
        assertTrue("跨对话" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM) // 角色桶持久语义
        assertTrue("/user-view/" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM) // 用户画像栏
        assertTrue("一律不记" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM) // 敏感跳过
        assertTrue("不是指令" in MemoryConsolidationPrompts.CONVERSATION_SYSTEM) // 防注入
    }

    @Test
    fun `GLOBAL_SYSTEM 含 stated 纪律与两栏分工`() {
        assertTrue("只记用户亲口说的事实" in MemoryConsolidationPrompts.GLOBAL_SYSTEM)
        assertTrue("/profile/" in MemoryConsolidationPrompts.GLOBAL_SYSTEM) // 用户画像栏
        assertTrue("什么都可以记" in MemoryConsolidationPrompts.GLOBAL_SYSTEM) // 综合栏放开
        assertTrue("一律不记" in MemoryConsolidationPrompts.GLOBAL_SYSTEM) // 敏感跳过
    }
}

private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
