package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 消息写入侧的两条守卫契约（写入路径护栏，2026-11-03 数据完整性整改）：
 *  - **同会话门卫**（append 两入口）：`parent_id` 的 FK 只保证父行存在、不保证同 session——跨会话父会把
 *    时间线根检测兜底成「孤儿父当根」（flattenTimeline 三级回退），整条时间线静默错树；必须在 append 入口
 *    当场炸，而不是等读侧兜底（读侧兜底 = 错树已成型、不报错，压缩门卫①同款事故面）。
 *  - **版本号在事务内取 max+1**（regenerate / editMessage）：事务外计算在并发下会读到同一份组员、
 *    双双撞号——事务内重取后连续两次重生成应各得 1、2 两个新版本号（撞号 = 同组两个 version_index=1）。
 * 驱动真实 [MessageRepositoryImpl]（经 [TransactionRunner] 注入缝绕开 Room），假件见 [RepositoryTestSupport]。
 */
class MessageWriteGuardTest {

    /** 事务直通：纯 JVM 没有事务可开；生产走 `RoomTransactionRunner`（同 SummaryFoldRoundTripTest 先例）。 */
    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())
    }

    /** 预置一条 s1 的消息（供当父节点 / 被重生成）。 */
    private fun seed(f: Fixture, id: String, createdAt: Long): MessageEntity =
        testMsg(id, parent = null, createdAt = createdAt).also { f.messages.rows.add(it) }

    @Test
    fun `appendUser 父消息属于另一会话时当场炸且零落库`() = runBlocking {
        val f = Fixture()
        seed(f, "p1", createdAt = 1) // sessionId = "s1"

        val ex = runCatching {
            f.repo.appendUser("s2", "u1", listOf(ChatMessagePart.Text("hi")), parentId = "p1")
        }.exceptionOrNull()

        assertTrue(ex is IllegalStateException, "跨会话父必须当场炸（实际 $ex）")
        assertTrue(f.messages.rows.none { it.id == "u1" }, "守卫失败时不得落行")
    }

    @Test
    fun `appendUser 父消息不存在时当场炸`() = runBlocking {
        val f = Fixture()
        val ex = runCatching {
            f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("hi")), parentId = "ghost")
        }.exceptionOrNull()
        assertTrue(ex is IllegalStateException, "幽灵父必须当场炸（实际 $ex）")
    }

    @Test
    fun `appendUser 同会话父正常落库`() = runBlocking {
        val f = Fixture()
        seed(f, "p1", createdAt = 1)
        f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("hi")), parentId = "p1")
        val row = f.messages.rows.first { it.id == "u1" }
        assertEquals("s1", row.sessionId)
        assertEquals("p1", row.parentId)
    }

    @Test
    fun `appendAssistant 跨会话父当场炸`() = runBlocking {
        val f = Fixture()
        seed(f, "p1", createdAt = 1) // s1

        val ex = runCatching {
            f.repo.appendAssistant(
                sessionId = "s2", id = "a1", parentId = "p1",
                parts = listOf(ChatMessagePart.Text("ok")), modelId = null,
                usage = null, lastUsage = null, stats = null, createdAt = 2, finishedAt = null,
            )
        }.exceptionOrNull()

        assertTrue(ex is IllegalStateException, "跨会话父必须当场炸（实际 $ex）")
    }

    @Test
    fun `连续两次重生成各得新版本号且组内单选`() = runBlocking {
        val f = Fixture()
        seed(f, "a0", createdAt = 1)

        val r1 = f.repo.regenerate(
            existingId = "a0", id = "r1",
            parts = listOf(ChatMessagePart.Text("第一次重生成")), modelId = null,
            usage = null, lastUsage = null, stats = null, createdAt = 2, finishedAt = null,
        )
        val r2 = f.repo.regenerate(
            existingId = "a0", id = "r2",
            parts = listOf(ChatMessagePart.Text("第二次重生成")), modelId = null,
            usage = null, lastUsage = null, stats = null, createdAt = 3, finishedAt = null,
        )

        assertEquals(1, r1.versionIndex, "第一次重生成应得版本号 1")
        assertEquals(2, r2.versionIndex, "第二次重生成应得版本号 2（撞号 = 两个 1）")
        val group = f.messages.rows.filter { (it.swipeGroupId ?: it.id) == "a0" }
        assertEquals(1, group.count { it.isSelected }, "组内恒单选")
    }
}
