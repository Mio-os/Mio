package com.mine.minechat.core.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackLevelsTest {
    @Test
    fun `stereo PCM bins follow frame count and detect actual silence`() {
        val output = mutableListOf<Float>()
        val levels = PlaybackLevelBins(100, 2, output::add)
        assertEquals(4, levels.framesPerBin)
        levels.addPcm16(ByteArray(16), 0, 16)
        assertEquals(listOf(0f), output)

        val loud = ByteArray(16) { if (it % 2 == 0) 0 else 127 }
        levels.addPcm16(loud, 0, 16)
        assertEquals(listOf(0f, 1f), output)
    }

    @Test
    fun `short final audio is measured and flushed once`() {
        val output = mutableListOf<Float>()
        val levels = PlaybackLevelBins(1000, 1, output::add)
        repeat(5) { levels.add(0.1f) }
        assertTrue(output.isEmpty())
        levels.flush()
        levels.flush()
        assertEquals(1, output.size)
        assertEquals(0.75f, output.single(), 0.01f)
    }

    @Test
    fun `stalled audio stops driving the mouth at the last volume`() {
        var now = 1_000_000L
        val volume = PlaybackVolume { now }
        volume.publish(0.7f)
        now += 80_000_000
        assertEquals(0.7f, volume.current())
        now += 60_000_000
        assertEquals(0f, volume.current())
        volume.publish(0.3f)
        assertEquals(0.3f, volume.current())
    }
}
