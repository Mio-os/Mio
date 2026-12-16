package com.mine.mio.core.repository

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReplyContextBudget
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 单轨 Agent 线性槽位 + 开场白锁死 + 增量 message_part 检查点核心契约测试：
// 1. 首条用户消息前：多版本开场白可自由切换；发出首条用户消息后原子清理未选中废稿并锁死切换（含旧库残留反例）；
// 2. 原地编辑：更新正文并清旧统计，同 ID 不派生版本；
// 3. 单轨截断：resetAfter（用户重试）与 resetFrom（助手重试）严格清理下游；
// 4. 增量检查点落库：appendFromIndex > 0 只增量插入新增分片（不删旧分片），终局复用同槽序。
class LinearSlotAndCheckpointTest {

    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())
    }

    @Test
    fun `greeting switches before first user message then locks prunes edits in place and truncates cleanly`() = runBlocking {
        val f = Fixture()
        // 正例：首条用户消息前，开场白多版本可自由切换
        val g0 = f.repo.seedGreeting("s1", "g", listOf("开场1", "开场2", "开场3"), selectedIndex = 0, createdAt = 1L)
        assertFalse(f.repo.hasUserMessage("s1"))
        assertEquals(listOf("g", "g_v1", "g_v2"), f.repo.getTimeline("s1").versions[g0.id])
        assertEquals(3, f.repo.versionsOf("g").size)

        f.repo.selectVersion("g_v1")
        assertEquals(listOf("g_v1"), f.repo.getTimeline("s1").messages.map { it.id })

        // 发出首条用户消息：立即锁死开场白并物理清掉 2 条未选中开场白废稿
        f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("问1")))
        assertTrue(f.repo.hasUserMessage("s1"))
        assertEquals(2, f.messages.rows.size, "2 条未选中开场白必须在首条用户消息落库时物理清理")
        assertEquals(listOf("g_v1"), f.repo.getTimeline("s1").versions["g_v1"])
        assertEquals(listOf("g_v1"), f.repo.versionsOf("g_v1").map { it.id })

        // 反例：即使旧库残留未选中兄弟行，发消息后 selectVersion 必无效且 versions 永远收口单元素
        f.messages.rows += f.messages.getById("g_v1")!!.copy(id = "legacy_v9", versionIndex = 9, isSelected = false)
        f.repo.selectVersion("legacy_v9")
        assertEquals(listOf("g_v1", "u1"), f.repo.getTimeline("s1").messages.map { it.id })
        assertEquals(listOf("g_v1"), f.repo.getTimeline("s1").versions["g_v1"])
        assertEquals(listOf("g_v1"), f.repo.versionsOf("g_v1").map { it.id })

        // 原地编辑 u1：同 ID 更新正文，不派生多版本分支
        val u1Edited = f.repo.editMessage("u1", listOf(ChatMessagePart.Text("问1-编辑")))
        assertEquals("u1", u1Edited.id)
        assertEquals(listOf("u1"), f.repo.versionsOf("u1").map { it.id })

        // 追加两轮对话，验证 resetFrom（助手重生成）与 resetAfter（用户重试）严格单轨截断
        f.repo.appendAssistant("s1", "a1", listOf(ChatMessagePart.Text("答1")), "m1", finishedAt = 10)
        f.repo.appendUser("s1", "u2", listOf(ChatMessagePart.Text("问2")))
        f.repo.appendAssistant("s1", "a2", listOf(ChatMessagePart.Text("答2")), "m1", finishedAt = 20)

        f.repo.resetFrom("a1")
        assertEquals(listOf("g_v1", "u1"), f.repo.getTimeline("s1").messages.map { it.id })

        f.repo.appendAssistant("s1", "a1_retry", listOf(ChatMessagePart.Text("答1-重试")), "m1", finishedAt = 30)
        f.repo.resetAfter("u1")
        assertEquals(listOf("g_v1", "u1"), f.repo.getTimeline("s1").messages.map { it.id })

        // 单条删除不级联下游
        f.repo.delete("g_v1")
        assertEquals(listOf("u1"), f.repo.getTimeline("s1").messages.map { it.id })
    }

    @Test
    fun `incremental checkpoint appends only new message parts and finish reuses same slot`() = runBlocking {
        val f = Fixture()
        f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("帮我查一下")))

        val tool1 = ChatMessagePart.Tool("read", "content1", "{}", toolCallId = "c1")
        val tool2 = ChatMessagePart.Tool("grep", "content2", "{}", toolCallId = "c2")
        val answer = ChatMessagePart.Text("查完了")

        // 第 1 轮检查点：首次落库
        f.repo.persistAssistantCheckpoint(
            sessionId = "s1",
            id = "r1",
            parts = listOf(tool1),
            modelId = "m1",
            stats = GenerationStats(requestCount = 1, interrupted = true, contextBudget = ReplyContextBudget(100, 10, 20)),
            createdAt = 100L,
            appendFromIndex = 0,
        )
        val deletesAfterFirst = f.parts.deleteByMessageCount
        val slotOrderAfterFirst = f.messages.getById("r1")!!.slotOrder
        assertTrue(f.repo.messageVersion("r1")!!.stats?.interrupted == true)

        // 第 2 轮检查点：appendFromIndex = 1 → 增量插入，不调用 deleteByMessage，仅写入新增分片（contextBudget 落盘在 message.stats_json）
        f.parts.insertCalls.clear()
        f.repo.persistAssistantCheckpoint(
            sessionId = "s1",
            id = "r1",
            parts = listOf(tool1, tool2),
            modelId = "m1",
            stats = GenerationStats(requestCount = 2, interrupted = true, contextBudget = ReplyContextBudget(200, 20, 40)),
            createdAt = 100L,
            appendFromIndex = 1,
        )
        assertEquals(deletesAfterFirst, f.parts.deleteByMessageCount, "增量落库不得全删重插旧分片")
        val incrementalInserted = f.parts.insertCalls.single()
        assertEquals(listOf("r1_p1"), incrementalInserted.map { it.id })
        val afterSecond = f.repo.messageVersion("r1")!!
        assertEquals(listOf(tool1, tool2), afterSecond.parts)
        assertEquals(ReplyContextBudget(200, 20, 40), afterSecond.stats?.contextBudget)

        // 终局落库：复用原槽序，清除 interrupted，写入 finishedAt
        val committed = f.repo.appendAssistant(
            sessionId = "s1",
            id = "r1",
            parts = listOf(tool1, tool2, answer),
            modelId = "m1",
            stats = GenerationStats(requestCount = 3, interrupted = false),
            createdAt = 100L,
            finishedAt = 250L,
        )
        assertEquals(slotOrderAfterFirst, committed.slotOrder)
        assertEquals(listOf(tool1, tool2, answer), committed.parts)
        assertFalse(f.repo.messageVersion("r1")!!.stats?.interrupted == true)
        assertNotNull(committed.finishedAt)
    }

    @Test
    fun `checkpoint during regenerate overwrites target slot cleanly at version zero`() = runBlocking {
        val f = Fixture()
        f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("问1")))
        f.repo.appendAssistant("s1", "a1", listOf(ChatMessagePart.Text("旧答")), "m1", finishedAt = 10)
        f.repo.appendUser("s1", "u2", listOf(ChatMessagePart.Text("问2")))

        val tool1 = ChatMessagePart.Tool("search", "hit", "{}", toolCallId = "c1")
        f.repo.persistAssistantCheckpoint(
            sessionId = "s1",
            id = "a1_new",
            parts = listOf(tool1),
            modelId = "m1",
            createdAt = 20L,
            appendFromIndex = 0,
            regenerateTargetId = "a1",
        )
        // 单轨覆写：旧 a1 已从槽位清除，versionIndex = 0
        assertEquals(listOf("u1", "a1_new", "u2"), f.repo.getTimeline("s1").messages.map { it.id })
        assertEquals(0, f.messages.getById("a1_new")!!.versionIndex)

        // 终局 regenerate 复用同槽位，保持单一版本不派生分支
        val finalMsg = f.repo.regenerate(
            existingId = "a1_new",
            id = "a1_new",
            parts = listOf(tool1, ChatMessagePart.Text("新答")),
            modelId = "m1",
            createdAt = 20L,
            finishedAt = 30L,
        )
        assertEquals(0, finalMsg.versionIndex)
        assertEquals(listOf("a1_new"), f.repo.versionsOf("a1_new").map { it.id })
        assertEquals(listOf("u1", "a1_new", "u2"), f.repo.getTimeline("s1").messages.map { it.id })
    }
}
