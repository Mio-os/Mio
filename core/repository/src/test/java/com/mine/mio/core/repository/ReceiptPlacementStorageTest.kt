package com.mine.mio.core.repository

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.TimelineWindowRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ReceiptPlacementStorageTest {
    @TempDir lateinit var dir: File
    private lateinit var db: MioDatabase
    private val repo get() = MessageRepositoryImpl(
        db.messageDao(), db.messagePartDao(), StubAttachmentRepository(), {}, RoomTransactionRunner(db),
    )
    private val ids = listOf("old", "A", "B", "C")
    private val parts = listOf(ChatMessagePart.Text("报告"))

    private fun open(): MioDatabase = Room.databaseBuilder<MioDatabase>(File(dir, "receipt-test.db").absolutePath)
        .setDriver(BundledSQLiteDriver())
        .build()

    @BeforeEach fun setup() = runBlocking {
        db = open()
        db.assistantDao().upsert(AssistantEntity("a", "a", ""))
        db.sessionDao().upsert(SessionEntity("s", "a", "s"))
        ids.forEachIndexed { i, id -> repo.appendUser("s", id, parts, ids.getOrNull(i - 1), MessageSource.SUBAGENT) }
    }

    @AfterEach fun close() {
        db.close()
    }

    @Test fun reopenKeepsPlacementsAcrossChatReadersAndOutOfContent() = runBlocking {
        repo.setReceiptPlacement(listOf("A", "B"), ReceiptPlacement.SAME_RUN)
        repo.setReceiptPlacement(listOf("C"), ReceiptPlacement.NEW_RUN)
        db.close()
        db = open()

        val expected = listOf(null, ReceiptPlacement.SAME_RUN, ReceiptPlacement.SAME_RUN, ReceiptPlacement.NEW_RUN)
        val timeline = repo.getTimeline("s").messages
        assertEquals(ids, timeline.map { it.id })
        assertEquals(expected, timeline.map { it.receiptPlacement })
        assertEquals(timeline, repo.getWindow("s", TimelineWindowRequest()).timeline.messages)
        for (message in timeline) {
            assertEquals(MessageSource.SUBAGENT, message.source)
            assertEquals(parts, message.parts)
            assertEquals(message, repo.versionsOf(message.id).single())
        }
        val dao = db.messagePartDao()
        assertEquals(ids.size, dao.searchContent("%", "s", 100).size)
        assertEquals(listOf("text"), dao.loadUsageAggRows().map { it.type })
        assertEquals(setOf(2L), dao.getWindowSizes(ids).map { it.chars }.toSet())
        assertEquals("receipt_placement", MessagePartEntity.RECEIPT_PLACEMENT)
        assertEquals("SAME_RUN", dao.getByMessage("B").single { it.type == MessagePartEntity.RECEIPT_PLACEMENT }.content)

        repo.insertSummary("s", "summary", "摘要", "old", "B", null)
        repo.unfoldSummary("summary")
        assertEquals(timeline, repo.getTimeline("s").messages)
        val edit = repo.editMessage("C", listOf(ChatMessagePart.Text("更正")))
        assertNull(edit.receiptPlacement)
        assertEquals(ReceiptPlacement.NEW_RUN, repo.versionsOf(edit.id).first { it.id == "C" }.receiptPlacement)
    }

    @Test fun batchRollsBackTogetherAndRedeliveryUsesOriginalRows() = runBlocking {
        val batch = listOf("A", "B")
        repo.setReceiptPlacement(batch, ReceiptPlacement.SAME_RUN)
        val failure = runCatching {
            repo.setReceiptPlacement(batch + "missing", ReceiptPlacement.NEW_RUN)
        }.exceptionOrNull()
        assertNotNull(failure)
        assertEquals(listOf(ReceiptPlacement.SAME_RUN, ReceiptPlacement.SAME_RUN),
            batch.map { repo.versionsOf(it).single().receiptPlacement })

        repeat(2) { repo.setReceiptPlacement(batch, ReceiptPlacement.NEW_RUN) }
        assertEquals(ids, repo.getTimeline("s").messages.map { it.id })
        for (id in batch) {
            val rows = db.messagePartDao().getByMessage(id)
            assertEquals(2, rows.size)
            assertEquals("NEW_RUN", rows.single { it.type == MessagePartEntity.RECEIPT_PLACEMENT }.content)
        }
        repo.setReceiptPlacement(batch, null)
        assertEquals(listOf(null, null), batch.map { repo.versionsOf(it).single().receiptPlacement })
        assertEquals(ids.size, db.messagePartDao().getBySession("s").size)
    }
}
