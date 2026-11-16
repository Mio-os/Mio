package com.mine.minechat.feature.chat.message

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class ReadWindowTest {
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
