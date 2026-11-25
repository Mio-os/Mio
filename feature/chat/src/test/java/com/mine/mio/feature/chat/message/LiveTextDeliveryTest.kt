package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.message.presentation.PresentationCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextDeliveryTest {
    @Test fun adaptiveCatchUpPacesSmallAndLargeBurstsSmoothly() {
        // 小增量按时间比例顺滑推进，不等像素高度锁步
        val small = PresentationCursor.nextCount(current = 10, target = 20, deltaMs = 16L)
        assertTrue("Expected smooth partial advance for small burst, got $small", small in 11..19)
        assertEquals(20, PresentationCursor.nextCount(current = 10, target = 20, deltaMs = PresentationCursor.CATCH_UP_MS))

        // 超大单包受单帧字符上限约束，绝不 1 帧砸完，但能多帧快速冲出
        val large = PresentationCursor.nextCount(current = 0, target = 5_000, deltaMs = 16L)
        assertEquals(PresentationCursor.MAX_CHARS_PER_FRAME, large)
    }

    @Test fun safeTextPrefixEndNeverSplitsSurrogatePair() {
        val text = "A\uD83D\uDE00B" // A + 😀 (2 UTF-16 code units) + B
        assertEquals(1, PresentationCursor.safePrefixEnd(text, 2))
        assertEquals(3, PresentationCursor.safePrefixEnd(text, 3))
        assertEquals(4, PresentationCursor.safePrefixEnd(text, 99))
    }

    @Test fun denseLinesAndFormulaRowsRespectNaturalSourceBoundaries() {
        val lines = "x\n".repeat(100)
        val tex = List(80) { "x" }.joinToString("\\\\")
        val nextLines = PresentationCursor.naturalPrefixEnd(lines, 0, 160, 16)
        val nextTex = PresentationCursor.naturalPrefixEnd(tex, 0, 160, 16)
        assertTrue(nextLines in 1 until 160)
        assertTrue(nextTex in 1 until 160)
        assertTrue(lines.take(nextLines).endsWith('\n'))
        assertTrue(tex.take(nextTex).endsWith("\\\\"))
        assertTrue(PresentationCursor.naturalPrefixEnd(lines, 0, 160, 48) > nextLines)
    }
}
