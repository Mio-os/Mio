package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MessageSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `message.source` 往返契约（2026-11-04 DSH MessageSource 对齐）：appendUser 的 source 原样落列、
 * 读侧原样回；**null（v48 之前的旧行 / 默认用户输入）回落 [MessageSource.USER]**——历史行语义不变。
 */
class MessageSourceRoundTripTest {

    /** 事务直通（同 MessageWriteGuardTest 先例：生产走 RoomTransactionRunner）。 */
    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())
    }

    @Test
    fun `appendUser 的 source 原样落列且读回一致`() = runBlocking {
        val f = Fixture()
        for (source in listOf(
            MessageSource.USER, MessageSource.SCHEDULE, MessageSource.GOAL,
            MessageSource.SUBAGENT, MessageSource.JOB, MessageSource.EXTERNAL,
        )) {
            val id = "u_$source"
            f.repo.appendUser("s1", id, listOf(ChatMessagePart.Text("内容")), parentId = null, source = source)
            val row = f.messages.rows.first { it.id == id }
            assertEquals(source, row.source, "写入侧丢了 source（$source）")
            assertEquals(source, row.toDomain().source, "读侧没原样回（$source）")
        }
    }

    @Test
    fun `旧行 source 为 null 时回落 user（历史行语义不变）`() {
        val row = testMsg("m1", parent = null, createdAt = 1).copy(source = null)
        assertEquals(MessageSource.USER, row.toDomain().source, "null 必须回落 user，不得原样透传")
    }
}
