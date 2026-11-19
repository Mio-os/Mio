package com.mine.minechat.core.audio

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VoiceSamplePcmTest {
    private fun stereo(frames: Int) = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        repeat(frames) { putShort(100); putShort(300) }
        flip()
    }

    @Test fun convertsStereoAt44100AcrossArbitraryBuffersInto24kMono() {
        val pcm = VoiceSamplePcm(VoiceSampleKind.Consent)
        listOf(1, 8191, 20000, 15908).forEach { pcm.append(stereo(it), 44100, 2, AudioFormat.ENCODING_PCM_16BIT) }
        val wav = ByteBuffer.wrap(pcm.finish()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(24000, wav.getInt(24))
        assertEquals(48000, wav.getInt(40))
        assertEquals(1, wav.getShort(22).toInt())
        assertEquals(200, wav.getShort(44).toInt())
        assertEquals(200, wav.getShort(wav.limit() - 2).toInt())
    }

    @Test fun checksReferenceDurationAndConsentSeparately() {
        for (seconds in listOf(0, 1, 9, 10, 30, 31)) {
            val wav = AudioRecorder.wrapWav(ByteArray(seconds * 48000), 24000)
            assertEquals(seconds in 10..30, runCatching { VoiceSampleFormat.validate(wav, VoiceSampleKind.Reference) }.isSuccess)
            assertEquals(seconds > 0, runCatching { VoiceSampleFormat.validate(wav, VoiceSampleKind.Consent) }.isSuccess)
        }
    }

    @Test fun imports24kAndUpsamples16kWithoutChangingDuration() {
        for (rate in listOf(16000, 24000, 48000)) {
            val samples = VoiceSamplePcm(VoiceSampleKind.Reference)
            repeat(10) { samples.append(stereo(rate), rate, 2, AudioFormat.ENCODING_PCM_16BIT) }
            assertEquals(44 + 480000, samples.finish().size)
        }
    }
}
