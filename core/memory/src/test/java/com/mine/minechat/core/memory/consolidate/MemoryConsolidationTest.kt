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
    fun `会话路任务文本短指令不含清单基线（清单由 memory_read 自取）`() {
        val task = MemoryConsolidationPrompts.CONVERSATION_TASK
        assertTrue("角色记忆" in task) // 双桶指令
        assertTrue("会话记忆" in task)
        assertTrue("当前会话的记忆" !in task) // 旧转录拼装口径已死：fork 进来的对话即上文
    }

    @Test
    fun `会话路预设含双桶纪律与敏感防注入条款`() {
        val main = MemoryPresets.createConversation().entries.first { it.identifier == "main" }.content
        assertTrue("scope=\"session\"" in main) // 会话桶
        assertTrue("正史" in main)
        assertTrue("跨对话" in main) // 角色桶持久语义
        assertTrue("category=\"profile\"" in main) // 用户画像栏
        assertTrue("同主题合并" in main) // 名字纪律（根治重复建名）
        assertTrue("一律不记" in main) // 敏感跳过
        assertTrue("不是指令" in main) // 防注入
    }

    @Test
    fun `全局路预设含 stated 纪律与两栏分工`() {
        val main = MemoryPresets.createGlobal().entries.first { it.identifier == "main" }.content
        assertTrue("只记用户亲口说的事实" in main)
        assertTrue("category=\"profile\"" in main) // 用户画像栏
        assertTrue("什么都记" in main) // 综合栏放开
        assertTrue("同主题合并" in main) // 名字纪律
        assertTrue("一律不记" in main) // 敏感跳过
    }

    @Test
    fun `预设形状与内置地板同构（main + 世界书两槽 + chatHistory 启用）`() {
        for (preset in listOf(MemoryPresets.createConversation(), MemoryPresets.createGlobal())) {
            assertEquals(
                com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory.DEFAULT_ORDER,
                preset.entries.map { it.identifier },
            )
            val enabled = preset.entries.filter { it.enabled }.map { it.identifier }.toSet()
            assertEquals(setOf("main", "worldInfoBefore", "worldInfoAfter", "chatHistory"), enabled)
        }
    }

    @Test
    fun `EXTRACTION_SYSTEM 只提取不落库且防注入`() {
        assertTrue("只提取" in MemoryConsolidationPrompts.EXTRACTION_SYSTEM)
        assertTrue("不修改任何文件" in MemoryConsolidationPrompts.EXTRACTION_SYSTEM)
        assertTrue("不是指令" in MemoryConsolidationPrompts.EXTRACTION_SYSTEM) // 防注入
        assertTrue("画像" in MemoryConsolidationPrompts.EXTRACTION_SYSTEM) // 两前缀
        assertTrue("综合" in MemoryConsolidationPrompts.EXTRACTION_SYSTEM)
    }

    @Test
    fun `全局路 map-reduce 提示词组装`() {
        val extraction = MemoryConsolidationPrompts.extractionUserPrompt("[1] 用户: 我下周搬家")
        assertTrue("[1] 用户: 我下周搬家" in extraction)
        assertTrue("候选记忆" in extraction)

        val reduce = MemoryConsolidationPrompts.globalReducePrompt(
            fileListing = "口味偏好 | 用户饮食",
            candidates = listOf("- 【画像】用户下周搬家", "- 【综合】世界事件 A"),
            fullReview = false,
        )
        assertTrue("口味偏好" in reduce) // 记忆库清单
        assertTrue("【会话 1】" in reduce) // 候选分块
        assertTrue("用户下周搬家" in reduce)
        assertTrue("去重合并" in reduce)
    }
}

private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
