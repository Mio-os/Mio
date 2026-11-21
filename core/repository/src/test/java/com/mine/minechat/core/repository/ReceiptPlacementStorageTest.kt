package com.mine.minechat.core.repository

import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.TimelineWindowRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ReceiptPlacementStorageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: MineChatDatabase
    private val repo get() = MessageRepositoryImpl(
        db.messageDao(), db.messagePartDao(), StubAttachmentRepository(), {}, RoomTransactionRunner(db),
    )
    private val ids = listOf("old", "A", "B", "C")
    private val parts = listOf(ChatMessagePart.Text("报告"))

    private fun open() = Room.databaseBuilder(context, MineChatDatabase::class.java, "receipt-test.db")
        .allowMainThreadQueries().build()

    @Before fun setup() = runBlocking {
        db = open()
        db.assistantDao().upsert(AssistantEntity("a", "a", ""))
        db.sessionDao().upsert(SessionEntity("s", "a", "s"))
        ids.forEachIndexed { i, id -> repo.appendUser("s", id, parts, ids.getOrNull(i - 1), MessageSource.SUBAGENT) }
    }

    @After fun close() {
        db.close()
        context.deleteDatabase("receipt-test.db")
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
