package com.mine.mio.core.contentui.delivery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextDeliveryTest {
    @Test fun adaptiveCatchUpPacesSmallAndLargeBurstsSmoothly() {
        // 小增量按时间比例顺滑推进，不等像素高度锁步
        val small = nextLiveTextCount(current = 10, target = 20, deltaMs = 16L)
        assertTrue("Expected smooth partial advance for small burst, got $small", small in 11..19)
        assertEquals(20, nextLiveTextCount(current = 10, target = 20, deltaMs = LiveTextCatchUpMs))

        // 超大单包受单帧字符上限约束，绝不 1 帧砸完，但能多帧快速冲出
        val large = nextLiveTextCount(current = 0, target = 5_000, deltaMs = 16L)
        assertEquals(MaxLiveTextCharsPerFrame, large)
    }

    @Test fun safeTextPrefixEndNeverSplitsSurrogatePair() {
        val text = "A\uD83D\uDE00B" // A + 😀 (2 UTF-16 code units) + B
        assertEquals(1, safeTextPrefixEnd(text, 2))
        assertEquals(3, safeTextPrefixEnd(text, 3))
        assertEquals(4, safeTextPrefixEnd(text, 99))
    }

    @Test fun denseLinesAndFormulaRowsRespectNaturalSourceBoundaries() {
        val lines = "x\n".repeat(100)
        val tex = List(80) { "x" }.joinToString("\\\\")
        val nextLines = naturalTextPrefixEnd(lines, 0, 160, 16)
        val nextTex = naturalTextPrefixEnd(tex, 0, 160, 16)
        assertTrue(nextLines in 1 until 160)
        assertTrue(nextTex in 1 until 160)
        assertTrue(lines.take(nextLines).endsWith('\n'))
        assertTrue(tex.take(nextTex).endsWith("\\\\"))
        assertTrue(naturalTextPrefixEnd(lines, 0, 160, 48) > nextLines)
    }
}
