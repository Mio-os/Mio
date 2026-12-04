package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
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
    fun rowAlignmentAcceptsMatchingKeysAndRejectsCountOrIndexMismatch() {
        val keys = listOf("new", "old")
        assertTrue(pageRowsAligned(2, listOf(1 to "old"), keys))
        assertTrue(pageRowsAligned(2, listOf(0 to "new", 1 to "old"), keys))
        assertFalse(pageRowsAligned(1, listOf(0 to "old"), keys))
        assertFalse(pageRowsAligned(2, listOf(0 to "old"), keys))
        assertFalse(pageRowsAligned(2, emptyList(), keys))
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
