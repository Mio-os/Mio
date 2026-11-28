package com.mine.mio.core.repository

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.session.StoredRunTerminal
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RunTerminalRepositoryTest {
    @Test fun terminalAndReplyCommitAndRollbackTogether(@TempDir dir: File) = runBlocking {
        val dbFile = File(dir, "run-terminal-test.db")
        suspend fun withDatabase(block: suspend (MioDatabase) -> Unit) {
            val db = Room.databaseBuilder<MioDatabase>(dbFile.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .build()
            try {
                block(db)
            } finally {
                db.close()
            }
        }
        val record = StoredRunTerminal("run", "s", "COMPLETED", """{"resultMessageId":"reply"}""")
        val parts = listOf(ChatMessagePart.Text("最终回复"))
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
    }
}
