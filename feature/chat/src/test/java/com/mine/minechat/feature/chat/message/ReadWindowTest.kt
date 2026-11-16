package com.mine.minechat.feature.chat.message

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ReadWindowTest {
    @Test
    fun restoredBodyPrependsPagesWithoutReplacingTheAnchorRow() {
        val block = SavedBodyBlock(2, 80, 36, 400, 1f, 2f)
        val pages = RestoredBodyPages(block, 180, IntArray(181) { it * 1000 })
        val first = pages.slices().filter { it.section == ReadSlice.Body }.map { it.range }
        assertEquals(listOf(60..79, 80..80, 81..100), first)
        pages.load(earlier = true)
        pages.load(earlier = false)
        val filled = pages.slices().filter { it.section == ReadSlice.Body }.map { it.range }
        assertEquals(listOf(40..59, 60..79, 80..80, 81..100, 101..120), filled)
        assertTrue(filled.containsAll(first))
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
