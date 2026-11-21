package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ComposerPillWaveformTest {

    @Test
    fun `新值从右侧进，旧值左移`() {
        val history = FloatArray(4) { it.toFloat() } // [0,1,2,3]
        val next = ComposerPillWaveform.pushSample(history, 0.9f)
        assertEquals(listOf(1f, 2f, 3f, 0.9f), next.toList())
    }

    @Test
    fun `幅度钳在 0 到 1 之间，不顶出胶囊`() {
        val next = ComposerPillWaveform.pushSample(FloatArray(2), 1.5f)
        assertEquals(1f, next.last())
        val low = ComposerPillWaveform.pushSample(floatArrayOf(0.5f, 0.5f), -0.3f)
        assertEquals(0f, low.last())
    }

    @Test
    fun `原历史不被就地改动（快照语义）`() {
        val history = FloatArray(3) { it.toFloat() }
        ComposerPillWaveform.pushSample(history, 5f)
        assertEquals(listOf(0f, 1f, 2f), history.toList(), "就地改会让旧快照参与下帧重组")
    }

    @Test
    fun `连续安静会把七根短柱收成七个点`() {
        var history = FloatArray(ComposerPillWaveform.SampleCount) { 1f }
        repeat(7) { history = ComposerPillWaveform.pushSample(history, 0f) }
        assertEquals(List(7) { 0f }, history.toList())
        assertSame(history, ComposerPillWaveform.pushSample(history, 0f))
    }
}
