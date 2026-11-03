package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 波形历史推进契约：新值入头（samples[0] = 现在）、旧值右移、越界钳制。
 * 方向写反（新值入尾）波形会「向左流」，与输入法方向相反。
 */
class ComposerPillWaveformTest {

    @Test
    fun `新值入头旧值右移`() {
        val history = FloatArray(4) { it.toFloat() } // [0,1,2,3]
        val next = ComposerPillWaveform.pushSample(history, 0.9f)
        assertEquals(listOf(0.9f, 0f, 1f, 2f), next.toList())
    }

    @Test
    fun `幅度钳在 0 到 1 之间，不顶出胶囊`() {
        val next = ComposerPillWaveform.pushSample(FloatArray(2), 1.5f)
        assertEquals(1f, next[0])
        val low = ComposerPillWaveform.pushSample(FloatArray(2), -0.3f)
        assertEquals(0f, low[0])
    }

    @Test
    fun `原历史不被就地改动（快照语义）`() {
        val history = FloatArray(3) { it.toFloat() }
        ComposerPillWaveform.pushSample(history, 5f)
        assertEquals(listOf(0f, 1f, 2f), history.toList(), "就地改会让旧快照参与下帧重组")
    }
}
