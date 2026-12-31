package com.mine.mio.di

import com.mine.mio.core.model.Pcm16Format
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SpeechSoundCacheImplTest {

    @Test
    fun `rejects path traversal keys and handles valid roundtrip`() = runBlocking {
        val dir = Files.createTempDirectory("speech-cache-test").toFile()
        try {
            val cache = SpeechSoundCacheImpl(dir)
            val outside = File(dir, "escape.bin")
            cache.write("../escape.bin", byteArrayOf(1, 2, 3))
            assertFalse(outside.exists(), "path traversal key must not write outside tts root")
            assertNull(cache.read("../escape.bin"))
            assertNull(cache.fileFor("a/b"))

            val payload = byteArrayOf(10, 20, 30, 40)
            cache.write("voice_ok.mp3", payload)
            assertArrayEquals(payload, cache.read("voice_ok.mp3"))

            val lowRate = Pcm16Format(sampleRate = 8, channelCount = 1)
            val pcm = byteArrayOf(1, 2, 3, 4)
            cache.storePcm("low_rate.wav", lowRate, flowOf(pcm)).toList()
            val readBack = cache.readPcm("low_rate.wav", lowRate)?.toList()?.fold(ByteArray(0)) { a, b -> a + b }
            assertArrayEquals(pcm, readBack)
        } finally {
            dir.deleteRecursively()
        }
    }
}
