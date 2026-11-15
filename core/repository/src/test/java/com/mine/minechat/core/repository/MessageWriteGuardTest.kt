package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 消息写入侧的两条守卫契约：append 同会话门卫（跨会话父 = 静默错树，必须当场炸）、
// 版本号在事务内取 max+1（事务外计算并发下撞号）；驱动真实 MessageRepositoryImpl
class MessageWriteGuardTest {

    // 事务直通：纯 JVM 没有事务可开；生产走 RoomTransactionRunner
    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())
    }

    // 预置一条 s1 的消息（供当父节点 / 被重生成）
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

    @Test
    fun `automation output follows its original reply after switching to a regenerated version`() = runBlocking {
        val f = Fixture()
        f.repo.appendUser("s1", "question", listOf(ChatMessagePart.Text("正文")), parentId = null)
        f.repo.appendAssistant(
            "s1", "original", "question", listOf(ChatMessagePart.Text("原稿")), null, finishedAt = 3,
        )
        f.repo.regenerate("original", "selected", listOf(ChatMessagePart.Text("重写")), null, finishedAt = 4)
        val attachment = ChatMessagePart.Image("file:///sample.png")

        assertTrue(f.repo.appendAutomationResult("s1", "original", "image-task", listOf(attachment)))
        assertEquals(false, f.repo.appendAutomationResult("s1", "original", "image-task", listOf(attachment)))
        assertEquals(false, f.repo.appendAutomationResult("s2", "selected", "image-task", listOf(attachment)))
        assertEquals(listOf("question", "original"), f.repo.automationBranch("s1", "original").map { it.id })
        assertEquals(listOf(attachment), f.repo.automationBranch("s1", "original").last().parts.filterIsInstance<ChatMessagePart.Image>())
        assertEquals(listOf(ChatMessagePart.Text("重写")), f.repo.getTimeline("s1").messages.last().parts)
    }
}
