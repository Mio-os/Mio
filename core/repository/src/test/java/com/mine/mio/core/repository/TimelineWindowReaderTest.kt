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
        val rows = (0 until 180).map { index -> row(index.toString(), (index - 1).toString().takeIf { index > 0 }, index) }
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
    fun oldVersionAnchorRestoresSelectedBranchAndTailUsesItsActualLeaf() = runBlocking {
        val rows = listOf(
            row("root", null, 1),
            row("old", "root", 2).copy(swipeGroupId = "g", isSelected = false),
            row("selected", "root", 3).copy(swipeGroupId = "g", versionIndex = 1),
            row("leaf", "selected", 4),
            row("discarded", "old", 5),
        )
        val source = FakeMessageDao(rows)
        val parts = FakeMessagePartDao(source)
        val restored = readTimelineWindow("chat", TimelineWindowRequest("discarded"), source, parts, Direct)
        assertEquals("selected", restored.restoredAnchorId)
        assertEquals(listOf("root", "selected", "leaf"), restored.timeline.messages.map { it.id })
        assertEquals(listOf("old", "selected"), restored.timeline.versions["selected"])
    }

    @Test
    fun cyclicPathFallbackStillReturnsWindowVersionsInVersionOrder() = runBlocking {
        val source = FakeMessageDao(listOf(
            row("selected", "child", 1).copy(swipeGroupId = "g", versionIndex = 1),
            row("child", "selected", 2),
            row("older", "child", 3).copy(swipeGroupId = "g", isSelected = false),
        ))

        val timeline = readTimelineWindow("chat", TimelineWindowRequest(), source, FakeMessagePartDao(source), Direct).timeline

        assertEquals(listOf("selected", "child", "older"), timeline.messages.map { it.id })
        assertEquals(listOf("older", "selected"), timeline.versions["selected"])
        assertEquals(listOf("older", "selected"), timeline.versions["older"])
    }

    private fun row(id: String, parent: String?, order: Int) =
        MessageEntity(
            id, "chat", "Assistant", parent, swipeGroupId = id, content = "", modelId = null,
            createdAt = order.toLong(),
        )

    private object Direct : TransactionRunner {
        override suspend fun <T> run(block: suspend () -> T): T = block()
    }
}
