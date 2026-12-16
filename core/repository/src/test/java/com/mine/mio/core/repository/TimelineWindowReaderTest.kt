package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.model.TimelineWindowMode
import com.mine.mio.core.model.TimelineWindowRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimelineWindowReaderTest {
    @Test
    fun coldReadAndAdjacentPagesOnlyFetchTheirPayloads() = runBlocking {
        val rows = (0 until 180).map { index -> row(index.toString(), index + 1) }
        val source = FakeMessageDao(rows)
        val parts = FakeMessagePartDao(source).apply {
            this.parts += rows.map { MessagePartEntity("p" + it.id, it.id, "text", content = "x".repeat(8_000)) }
        }
        val payloadReads = mutableListOf<List<String>>()
        val dao = object : MessageDao by source {
            override suspend fun getBySession(sessionId: String) = error("Read all messages")
        }
        val partDao = object : MessagePartDao by parts {
            override suspend fun getBySession(sessionId: String) = error("Read all parts")
            override suspend fun getByMessages(ids: List<String>): List<MessagePartEntity> {
                payloadReads += ids
                return parts.getByMessages(ids)
            }
        }
        suspend fun fetch(request: TimelineWindowRequest) = readTimelineWindow("chat", request, dao, partDao, Direct)
        val restored = fetch(TimelineWindowRequest("40"))
        assertEquals((37..48).map(Int::toString), restored.timeline.messages.map { it.id })
        assertEquals("40", restored.restoredAnchorId)
        assertTrue(restored.hasOlder)
        assertEquals(131, restored.newerCount)

        val older = fetch(TimelineWindowRequest("37", TimelineWindowMode.Before))
        val newer = fetch(TimelineWindowRequest("48", TimelineWindowMode.After))
        assertEquals((25..36).map(Int::toString), older.timeline.messages.map { it.id })
        assertEquals((49..60).map(Int::toString), newer.timeline.messages.map { it.id })
        assertEquals(listOf(12, 12, 12), payloadReads.map { it.size })
    }

    @Test
    fun oldVersionAnchorRestoresSelectedVersionOfSameSlotWithoutHidingDownstream() = runBlocking {
        val rows = listOf(
            row("root", 1),
            row("old", 2).copy(slotId = "g", isSelected = false),
            row("selected", 2).copy(slotId = "g", versionIndex = 1, createdAt = 3),
            row("leaf", 3),
        )
        val source = FakeMessageDao(rows)
        val parts = FakeMessagePartDao(source)
        val restored = readTimelineWindow("chat", TimelineWindowRequest("old"), source, parts, Direct)
        assertEquals("selected", restored.restoredAnchorId)
        assertEquals(listOf("root", "selected", "leaf"), restored.timeline.messages.map { it.id })
        assertEquals(listOf("old", "selected"), restored.timeline.versions["selected"])
    }

    @Test
    fun windowVersionsAlwaysReturnInVersionIndexOrder() = runBlocking {
        val source = FakeMessageDao(
            listOf(
                row("selected", 1).copy(slotId = "g", versionIndex = 1, createdAt = 1),
                row("child", 2),
                row("older", 1).copy(slotId = "g", versionIndex = 0, isSelected = false, createdAt = 3),
            ),
        )

        val timeline = readTimelineWindow("chat", TimelineWindowRequest(), source, FakeMessagePartDao(source), Direct).timeline

        assertEquals(listOf("selected", "child"), timeline.messages.map { it.id })
        assertEquals(listOf("older", "selected"), timeline.versions["selected"])
    }

    @Test
    fun lockedSessionWithUserMessageCollapsesWindowVersionsToSingleSelectedId() = runBlocking {
        val source = FakeMessageDao(
            listOf(
                row("g_old", 1).copy(slotId = "g", versionIndex = 0, isSelected = false),
                row("g_sel", 1).copy(slotId = "g", versionIndex = 1, isSelected = true),
                row("u1", 2).copy(role = "User"),
                row("a1_old", 3).copy(slotId = "a1", versionIndex = 0, isSelected = false),
                row("a1_sel", 3).copy(slotId = "a1", versionIndex = 1, isSelected = true),
            ),
        )

        val timeline = readTimelineWindow("chat", TimelineWindowRequest(), source, FakeMessagePartDao(source), Direct).timeline

        assertEquals(listOf("g_sel", "u1", "a1_sel"), timeline.messages.map { it.id })
        assertEquals(listOf("g_sel"), timeline.versions["g_sel"])
        assertEquals(listOf("u1"), timeline.versions["u1"])
        assertEquals(listOf("a1_sel"), timeline.versions["a1_sel"])
    }

    private fun row(id: String, slotIndex: Int) =
        MessageEntity(
            id = id,
            sessionId = "chat",
            role = "Assistant",
            slotId = id,
            slotOrder = slotIndex.toLong() * SLOT_STEP,
            preview = "",
            modelId = null,
            createdAt = slotIndex.toLong(),
        )

    private object Direct : TransactionRunner {
        override suspend fun <T> run(block: suspend () -> T): T = block()
    }
}
