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

// 自由组合式线性槽位 + 增量 message_part 检查点核心契约测试：
// 1. 自由组合切换：切第 2 楼版本，第 3/4 楼原封不动保留；
// 2. 编辑新增版本：同槽位新增版本并选中，旧版本保留可切，下游不动；
// 3. 单版本删除：仅删本版本并切相邻版本；本槽最后一条删完仅移本槽不级联下游；
// 4. 历史槽位重生成：在中间楼层重生成追加新版本，不删下文；
// 5. 增量检查点落库：appendFromIndex > 0 只增量插入新增分片（不删旧分片），终局复用同槽序。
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
    fun `free combination switching edit delete and middle regenerate preserve downstream slots`() = runBlocking {
        val f = Fixture()
        f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("问1")))
        f.repo.appendAssistant("s1", "a1_v0", listOf(ChatMessagePart.Text("答1-v0")), "m1", finishedAt = 10)
        f.repo.appendUser("s1", "u2", listOf(ChatMessagePart.Text("问2")))
        f.repo.appendAssistant("s1", "a2_v0", listOf(ChatMessagePart.Text("答2-v0")), "m1", finishedAt = 20)

        // 中间楼层（a1）重生成：不删下文 u2 / a2_v0，仅在 a1 槽位新增 v1 并选中
        val a1v1 = f.repo.regenerate("a1_v0", "a1_v1", listOf(ChatMessagePart.Text("答1-v1")), "m1", finishedAt = 30)
        assertEquals("a1_v0", a1v1.slotId)
        assertEquals(listOf("u1", "a1_v1", "u2", "a2_v0"), f.repo.getTimeline("s1").messages.map { it.id })

        // 第 4 楼（a2）也重生成一版
        f.repo.regenerate("a2_v0", "a2_v1", listOf(ChatMessagePart.Text("答2-v1")), "m1", finishedAt = 40)
        assertEquals(listOf("u1", "a1_v1", "u2", "a2_v1"), f.repo.getTimeline("s1").messages.map { it.id })

        // 自由组合：把第 2 楼切回 a1_v0，第 4 楼保持 a2_v1 不变
        f.repo.selectVersion("a1_v0")
        assertEquals(listOf("u1", "a1_v0", "u2", "a2_v1"), f.repo.getTimeline("s1").messages.map { it.id })

        // 编辑第 1 楼 u1：同槽新增版本，下游 a1_v0 / u2 / a2_v1 全部保留
        val u1Edited = f.repo.editMessage("u1", listOf(ChatMessagePart.Text("问1-编辑")))
        assertEquals("u1", u1Edited.slotId)
        assertEquals(listOf(u1Edited.id, "a1_v0", "u2", "a2_v1"), f.repo.getTimeline("s1").messages.map { it.id })
        assertEquals(listOf("u1", u1Edited.id), f.repo.versionsOf("u1").map { it.id })

        // 删除当前选中的 u1Edited：只删本版本并自动切回相邻版本 u1，下游不丢
        f.repo.delete(u1Edited.id)
        assertEquals(listOf("u1", "a1_v0", "u2", "a2_v1"), f.repo.getTimeline("s1").messages.map { it.id })

        // 删除本槽最后一条 u1：仅移掉第 1 楼本身，下游 a1_v0 / u2 / a2_v1 不级联删除
        f.repo.delete("u1")
        assertEquals(listOf("a1_v0", "u2", "a2_v1"), f.repo.getTimeline("s1").messages.map { it.id })

        // resetAfter：显式截断槽序大于目标的下游
        f.repo.resetAfter("a1_v0")
        assertEquals(listOf("a1_v0"), f.repo.getTimeline("s1").messages.map { it.id })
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
    fun `checkpoint during regenerate lands inside target slot and final regenerate keeps single version`() = runBlocking {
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
        // 检查点已在原槽位生效，且下文 u2 未动
        assertEquals(listOf("u1", "a1_new", "u2"), f.repo.getTimeline("s1").messages.map { it.id })
        assertEquals(1, f.messages.getById("a1_new")!!.versionIndex)

        // 终局 regenerate 复用同 versionIndex=1，不产生重复版本号
        val finalMsg = f.repo.regenerate(
            existingId = "a1",
            id = "a1_new",
            parts = listOf(tool1, ChatMessagePart.Text("新答")),
            modelId = "m1",
            createdAt = 20L,
            finishedAt = 30L,
        )
        assertEquals(1, finalMsg.versionIndex)
        assertEquals(listOf("a1", "a1_new"), f.repo.versionsOf("a1").map { it.id })
        assertEquals(listOf("u1", "a1_new", "u2"), f.repo.getTimeline("s1").messages.map { it.id })
    }
}
