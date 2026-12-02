package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 消息写入侧契约：单调槽序分配、幂等重投复用原槽位、版本号在事务内取 max+1、自动化支线保真。
class MessageWriteGuardTest {

    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())
    }

    private fun seed(f: Fixture, id: String, createdAt: Long): MessageEntity =
        testMsg(id, createdAt = createdAt).also { f.messages.rows.add(it) }

    @Test
    fun `appendUser 分配递增槽序且幂等重投复用原槽位`() = runBlocking {
        val f = Fixture()
        val u1 = f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("hi")))
        val u2 = f.repo.appendUser("s1", "u2", listOf(ChatMessagePart.Text("next")))
        assertTrue(u2.slotOrder > u1.slotOrder)

        val retried = f.repo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("hi updated")))
        assertEquals(u1.slotId, retried.slotId)
        assertEquals(u1.slotOrder, retried.slotOrder)
        assertEquals(listOf("u1", "u2"), f.repo.getTimeline("s1").messages.map { it.id })
    }

    @Test
    fun `连续两次重生成各得新版本号且槽内单选`() = runBlocking {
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
        val slot = f.messages.rows.filter { it.slotId == "a0" }
        assertEquals(1, slot.count { it.isSelected }, "槽内恒单选")
    }

    @Test
    fun `automation output follows its original reply after switching to a regenerated version`() = runBlocking {
        val f = Fixture()
        f.repo.appendUser("s1", "question", listOf(ChatMessagePart.Text("正文")))
        f.repo.appendAssistant(
            "s1", "original", listOf(ChatMessagePart.Text("原稿")), null, finishedAt = 3,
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
