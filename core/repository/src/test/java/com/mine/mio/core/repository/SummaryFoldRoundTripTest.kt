package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 上下文压缩「插入摘要 → 展开」往返测试（线性槽位中点槽序 + 槽距不足重排 + 展开仅删摘要行）。
class SummaryFoldRoundTripTest {

    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture(initial: List<MessageEntity> = baseRows()) {
        val messages = FakeMessageDao(initial)
        val parts = FakeMessagePartDao(messages)
        val repo: MessageRepository =
            MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())

        suspend fun chain(): List<String> = repo.getTimeline("s1").messages.map { it.id }

        suspend fun insertSummary(foldedToId: String, id: String = "S", sessionId: String = "s1") =
            repo.insertSummary(
                sessionId = sessionId,
                id = id,
                content = "前情摘要",
                foldedFromId = "u1",
                foldedToId = foldedToId,
                modelId = "m1",
            )
    }

    private companion object {
        fun baseRows() = listOf(
            testMsg("g", slotOrder = 10_000L, createdAt = 1),
            testMsg("u1", slotOrder = 20_000L, createdAt = 2),
            testMsg("a1", slotOrder = 30_000L, createdAt = 3),
            testMsg("u2", slotOrder = 40_000L, createdAt = 4),
            testMsg("a2", slotOrder = 50_000L, createdAt = 5),
        )

        suspend fun assertBlocked(block: suspend () -> Unit): String {
            val ex = runCatching { block() }.exceptionOrNull()
            assertTrue(ex is IllegalStateException, "应抛 IllegalStateException，实际：$ex")
            return ex!!.message.orEmpty()
        }
    }

    @Test
    fun `往返 插入摘要再展开 逐行回到压缩前的原状`() = runBlocking {
        val f = Fixture()
        val beforeRows = f.messages.rows.toList()

        val summary = f.insertSummary(foldedToId = "a1", id = "S")
        assertEquals(35_000L, summary.slotOrder)
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), f.chain())

        f.repo.unfoldSummary("S")

        assertEquals(listOf("g", "u1", "a1", "u2", "a2"), f.chain())
        assertEquals(beforeRows, f.messages.rows)
    }

    @Test
    fun `相邻槽序间距为 1 时自动重排槽序后再插摘要`() = runBlocking {
        val tight = listOf(
            testMsg("u1", slotOrder = 10L, createdAt = 1),
            testMsg("a1", slotOrder = 11L, createdAt = 2),
            testMsg("u2", slotOrder = 12L, createdAt = 3),
        )
        val f = Fixture(tight)

        val summary = f.insertSummary(foldedToId = "a1", id = "S")
        assertEquals(listOf("u1", "a1", "S", "u2"), f.chain())
        assertTrue(summary.slotOrder > f.messages.getById("a1")!!.slotOrder)
        assertTrue(summary.slotOrder < f.messages.getById("u2")!!.slotOrder)
    }

    @Test
    fun `摘要行是一条带 Summary 分片的普通消息 折叠缝落在它身上`() = runBlocking {
        val f = Fixture()
        f.insertSummary(foldedToId = "a1", id = "S")

        val chain = f.repo.getTimeline("s1").messages
        val summary = chain.single { it.id == "S" }
        assertEquals(ChatRole.Assistant, summary.role)
        val part = summary.parts.single() as ChatMessagePart.Summary
        assertEquals("前情摘要", part.content)
        assertEquals("u1", part.foldedFromId)
        assertEquals("a1", part.foldedToId)
        assertEquals(3, ChainWindow.foldStartIndex(chain))
    }

    @Test
    fun `折到非选中版本行 抛异常`() = runBlocking {
        val rows = listOf(
            testMsg("g", slotOrder = 10_000L, createdAt = 1),
            testMsg("u1", slotOrder = 20_000L, createdAt = 2),
            testMsg("a1", slotId = "a1", slotOrder = 30_000L, version = 0, selected = false, createdAt = 3),
            testMsg("a1b", slotId = "a1", slotOrder = 30_000L, version = 1, selected = true, createdAt = 4),
            testMsg("u2", slotOrder = 40_000L, createdAt = 5),
            testMsg("a2", slotOrder = 50_000L, createdAt = 6),
        )
        val msg = assertBlocked { Fixture(rows).insertSummary(foldedToId = "a1", id = "S") }
        assertTrue(msg.contains("不是当前选中版本"), "实际消息：$msg")
    }

    @Test
    fun `折到链尾 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "a2", id = "S") }
        assertTrue(msg.contains("无可保留的历史"), "实际消息：$msg")
    }

    @Test
    fun `跨会话折叠 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "a1", id = "S", sessionId = "s2") }
        assertTrue(msg.contains("不是传入的 s2"), "实际消息：$msg")
    }

    @Test
    fun `折叠点不存在 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "ghost", id = "S") }
        assertTrue(msg.contains("折叠区间末条消息不存在"), "实际消息：$msg")
    }

    @Test
    fun `对普通消息调展开 抛异常而不是删掉消息`() = runBlocking {
        val f = Fixture()
        val msg = assertBlocked { f.repo.unfoldSummary("a1") }
        assertTrue(msg.contains("不是摘要行"), "实际消息：$msg")
        assertEquals(listOf("g", "u1", "a1", "u2", "a2"), f.chain())
    }

    @Test
    fun `展开不存在的摘要 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().repo.unfoldSummary("ghost") }
        assertTrue(msg.contains("摘要行不存在"), "实际消息：$msg")
    }
}
