package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class ReadWindowTest {
    @Test
    fun savedAnchorUsesTheVisibleRowAndFallsBackWhenLayoutIsOneFrameBehind() {
        val data = List(1024) { ChatMessage("m$it", ChatRole.Assistant, emptyList()) }
        var reads = 0
        val messages = object : AbstractList<ChatMessage>() {
            override val size = data.size
            override fun get(index: Int): ChatMessage {
                reads++
                return data[index]
            }
        }
        val rows = listOf(MessageReadRow(900), MessageReadRow(900), MessageReadRow(901))
        repeat(480) { assertEquals(900, readAnchorIndex("m900", it % 2, rows, messages)) }
        assertEquals(480, reads)
        assertEquals(901, readAnchorIndex("m901", 0, rows, messages))
        assertEquals(0, readAnchorIndex("m0", 5, rows, messages))
        assertEquals(-1, readAnchorIndex("removed", 1, rows, messages))
    }

    @Test
    fun coldTailStartsFromAValidLastItemWithAnOffsetBeyondATallReply() {
        val start = initialMessageListPosition(itemCount = 6, readIndex = null, readOffset = 0, coldTail = true)
        assertEquals(5, start.index)
        assertTrue(start.offset > 17_722)
    }

    @Test
    fun coldHistoryUsesTheSavedRowAndOffset() {
        val start = initialMessageListPosition(itemCount = 6, readIndex = 2, readOffset = 31, coldTail = true)
        assertEquals(InitialMessageListPosition(2, 31), start)
    }

    @Test
    fun restoredBodyPrependsPagesWithoutReplacingTheAnchorRow() {
        val block = SavedBodyBlock(2, 80, 36, 400, 1f, 2f)
        val pages = RestoredBodyPages(block, 180, IntArray(181) { it * 1000 })
        val first = pages.slices().filter { it.section == ReadSlice.Body }.map { it.range }
        assertEquals((60..100).toList(), first.flatMap { it.toList() })
        assertTrue(first.all { it.last - it.first < 4 })
        assertEquals(80..80, pages.slices().single { it.restore == block }.range)
        pages.attach(earlier = true, range = pages.availableRange(earlier = true, boundary = 60))
        pages.attach(earlier = false, range = pages.availableRange(earlier = false, boundary = 101))
        val filled = pages.slices().filter { it.section == ReadSlice.Body }.map { it.range }
        assertEquals((40..120).toList(), filled.flatMap { it.toList() })
        assertTrue(filled.containsAll(first))
    }

    @Test
    fun historyPagesKeepTheOldRowsWhenTheirLastGroupIsPartial() {
        val pages = HistoryBodyPages(0, 22, IntArray(23) { it * 3_000 })
        val first = pages.slices().filter { it.section == ReadSlice.Body }
        assertEquals(listOf(0..3, 4..5), first.map { it.range })
        pages.loadNext()
        val next = pages.slices().filter { it.section == ReadSlice.Body }
        assertEquals(first, next.take(first.size))
        assertEquals((0..11).toList(), next.flatMap { it.range.toList() })
    }

    @Test
    fun latestLongReplyKeepsTheTailRowsWhenEarlierPageIsAttached() {
        val pages = HistoryBodyPages(0, 22, IntArray(23) { it * 3_000 }, fromEnd = true)
        val initial = pages.slices().filter { it.section == ReadSlice.Body }
        assertEquals((16..21).toList(), initial.flatMap { it.range.toList() })
        assertEquals(ReadSlice.LoadBefore, pages.slices().first().section)
        pages.loadPrevious()
        val next = pages.slices().filter { it.section == ReadSlice.Body }
        assertEquals(initial, next.takeLast(initial.size))
        assertEquals((10..21).toList(), next.flatMap { it.range.toList() })
    }

    @Test
    fun restoredMultipartReplyKeepsOtherBodyPartsAndCardsOutOfTheAnchorRow() {
        val parts = listOf(
            ChatMessagePart.Text("previous"),
            ChatMessagePart.Tool("search", "result"),
            ChatMessagePart.Text("anchor"),
            ChatMessagePart.Text("following"),
        )
        val message = ChatMessage("reply", ChatRole.Assistant, parts)
        val artifact = MarkdownArtifact(
            emptyList(),
            listOf(
                DocumentBlock.Paragraph("p0", listOf(InlineNode.Text("first"))),
                DocumentBlock.Paragraph("p1", listOf(InlineNode.Text("second"))),
            ),
        )
        val prepared = PreparedMarkdown(message, parts, mapOf(0 to artifact, 2 to artifact, 3 to artifact), 0,
            MarkdownDisplayInputs(false, null, null))
        val saved = SavedBodyBlock(2, 1, 17, 400, 1f, 2f)
        val restore = RestoredBodyPages(saved, 2, IntArray(0), artifact).slices()
        val plans = HistoryBodyRows().update(listOf(message), message.id, 2, null, false, true, mapOf(message.id to prepared), false)
        val slices = messageReadRows(listOf(message), message.id, restore, plans).mapNotNull { it.slice }
        assertEquals(listOf(0, 0, 2, 2, 3, 3), slices.filter { it.section == ReadSlice.Body }.map { it.part })
        assertEquals(1, slices.single { it.section == ReadSlice.Part }.part)
        assertEquals(1..1, slices.single { it.restore == saved }.range)
        assertEquals(slices.size, slices.map { it.key(message.id) }.toSet().size)
    }

    @Test
    fun anOlderPageOf120RowsIsPublishedIn32RowBatchesFromTheSeam() {
        val target = List(125) { "row-$it" }
        val existing = target.takeLast(5)
        var shown = requireNotNull(retainedRowRange(target, existing))
        val counts = mutableListOf<Int>()
        while (shown != target.indices) {
            val next = nextPageRowRange(shown, target.size)
            assertEquals(shown.last, next.last)
            counts += next.count() - shown.count()
            shown = next
        }
        assertEquals(listOf(32, 32, 32, 24), counts)
    }

    @Test
    fun rowAcknowledgementAllowsGestureMotionButRejectsAnIndexFallbackOrJump() {
        val before = listOf(LaidPageRow("old", 0, 10, 100))
        val keys = listOf("new", "old")
        assertTrue(pageRowsStayedInPlace(before, listOf(LaidPageRow("old", 1, 34, 100)), keys, 24, 200))
        assertFalse(pageRowsStayedInPlace(before, listOf(LaidPageRow("old", 1, 49, 100)), keys, 24, 200))
        assertFalse(pageRowsStayedInPlace(before, listOf(LaidPageRow("new", 0, 34, 100)), keys, 24, 200))
    }

    @Test
    fun aDragAndItsFlingShareOneAttachmentAcrossBothPageTypes() {
        val intent = PageScrollIntent()
        assertFalse(intent.takePage())
        assertFalse(intent.warmOnce())
        intent.update(5f, userInput = true)
        assertTrue(intent.warmOnce())
        assertFalse(intent.warmOnce())
        assertTrue(intent.takePage())
        intent.update(-5f, userInput = true)
        assertFalse(intent.takePage())
        intent.update(-9f, userInput = false)
        assertFalse(intent.takePage())
        intent.stop()
        intent.update(-5f, userInput = true)
        assertTrue(intent.warmOnce())
        assertTrue(intent.takePage())
    }

    @Test
    fun coldLayoutAndProgrammaticScrollCannotArmPagination() {
        val intent = PageScrollIntent()
        intent.update(4f, userInput = false)
        assertEquals(0, intent.direction)
        intent.update(-4f, userInput = true)
        intent.update(-6f, userInput = false)
        assertEquals(-1, intent.direction)
        intent.stop()
        intent.update(5f, userInput = false)
        assertEquals(0, intent.direction)
    }
}
