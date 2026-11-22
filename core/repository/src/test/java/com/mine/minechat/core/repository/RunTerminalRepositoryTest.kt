package com.mine.minechat.core.repository

import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.domain.session.StoredRunTerminal
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class RunTerminalRepositoryTest {
    @Test fun terminalAndReplyCommitAndRollbackTogether() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "run-terminal-test.db"
        suspend fun withDatabase(block: suspend (MineChatDatabase) -> Unit) {
            val db = Room.databaseBuilder(context, MineChatDatabase::class.java, name).allowMainThreadQueries().build()
            try {
                block(db)
            } finally {
                db.close()
            }
        }
        val record = StoredRunTerminal("run", "s", "COMPLETED", """{"resultMessageId":"reply"}""")
        val parts = listOf(ChatMessagePart.Text("最终回复"))
        try {
            withDatabase { db ->
                db.assistantDao().upsert(AssistantEntity("a", "a", ""))
                db.sessionDao().upsert(SessionEntity("s", "a", "s"))
                val tx = RoomTransactionRunner(db)
                val messages = MessageRepositoryImpl(db.messageDao(), db.messagePartDao(), StubAttachmentRepository(), {}, tx)
                val terminals = RunTerminalRepositoryImpl(db.runTerminalDao(), db.sessionDao(), tx)
                messages.appendUser("s", "user", listOf(ChatMessagePart.Text("问题")), null)

                val failure = runCatching {
                    terminals.commit(record) {
                        messages.appendAssistant("s", "reply", "user", parts, null)
                        error("rollback")
                    }
                }.exceptionOrNull()
                assertEquals("rollback", failure?.message)
                assertNull(db.messageDao().getById("reply"))
                assertNull(terminals.state("run"))
                assertTrue(terminals.commit(record) {
                    messages.appendAssistant("s", "reply", "user", parts, null)
                })
                val duplicate = runCatching {
                    terminals.commit(record) { messages.appendAssistant("s", "duplicate", "user", parts, null) }
                }
                assertTrue(duplicate.isFailure)
                assertNull(db.messageDao().getById("duplicate"))
            }
            withDatabase { db ->
                val terminals = RunTerminalRepositoryImpl(db.runTerminalDao(), db.sessionDao(), RoomTransactionRunner(db))
                assertEquals(listOf(record), terminals.load())
                assertEquals("最终回复", db.messageDao().getById("reply")?.content)
                assertEquals("最终回复", db.messagePartDao().getByMessage("reply").single().content)
                db.sessionDao().deleteById("s")
                assertNull(terminals.state("run"))
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }
}
