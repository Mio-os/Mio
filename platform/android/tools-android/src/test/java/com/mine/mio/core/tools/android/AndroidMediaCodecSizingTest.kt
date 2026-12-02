package com.mine.mio.core.tools.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidMediaCodecSizingTest {

    @Test
    fun `keeps small images unchanged`() {
        val (w, h) = AndroidMediaCodec.computeTargetSize(1280, 2800, maxEdge = 8_000, maxPixels = 4_000_000L)
        assertEquals(1280, w)
        assertEquals(2800, h)
        assertEquals(1, AndroidMediaCodec.computeSampleSize(1280, 2800, w, h))
    }

    @Test
    fun `scales large photo down to 4MP without power-of-2 undershooting`() {
        val (w, h) = AndroidMediaCodec.computeTargetSize(4000, 3000, maxEdge = 8_000, maxPixels = 4_000_000L)
        assertTrue(w.toLong() * h <= 4_000_000L)
        assertTrue(w.toLong() * h > 3_900_000L)
        assertEquals(4.0 / 3.0, w.toDouble() / h.toDouble(), 0.01)
        // 4000/2=2000 < 2309，不能粗采到 2 倍导致缩过头
        assertEquals(1, AndroidMediaCodec.computeSampleSize(4000, 3000, w, h))
    }

    @Test
    fun `clamps ultra-tall screenshot long edge to 8000px`() {
        val (w, h) = AndroidMediaCodec.computeTargetSize(100, 20_000, maxEdge = 8_000, maxPixels = 4_000_000L)
        assertEquals(40, w)
        assertEquals(8_000, h)
        assertEquals(2, AndroidMediaCodec.computeSampleSize(100, 20_000, w, h))
    }
}
