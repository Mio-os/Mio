package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ProviderSpeechServiceTest {
    private class Cache : SpeechSoundCache {
        val entries = mutableMapOf<String, ByteArray>()
        override suspend fun read(key: String): ByteArray? = entries[key]
        override suspend fun write(key: String, audio: ByteArray) { entries[key] = audio }
        override suspend fun fileFor(key: String): File? = if (key in entries) File(key) else null
    }

    private fun service(cache: Cache, synthesize: suspend (String) -> ByteArray) = SpeechService(
        tts = object : TtsRepository {
            override suspend fun synthesize(
                provider: Provider, modelName: String, voice: String, text: String,
                responseFormat: String, protocol: VoiceProtocol, instruction: String,
            ): ByteArray = synthesize(text)
        },
        asr = object : AsrRepository {
            override suspend fun transcribe(
                provider: Provider, modelName: String, audio: ByteArray, fileName: String,
                language: String, prompt: String, protocol: VoiceProtocol,
            ): String = error("本测试只合成")
        },
        cache = cache,
    )

    @Test
    fun `Qwen 拆分过长文本时保留 emoji，且二次朗读复用 WAV 缓存`() = runTest {
        val profile = VoiceProfile(
            id = "qw", protocol = VoiceProtocol.Qwen, model = "qwen3-tts-flash", apiKey = "key",
        )
        val segments = mutableListOf<String>()
        val speech = service(Cache()) { segments += it; byteArrayOf(1) }
        val text = "字".repeat(599) + "🙂" + "词".repeat(600)
        val files = speech.synthesizeToFiles(profile, text)
        assertEquals(listOf(599, 600, 2), segments.map(String::length))
        assertEquals(text, segments.joinToString(""))
        assertTrue(files.all { it.extension == "wav" })
        assertEquals(files, speech.synthesizeToFiles(profile, text))
        assertEquals(3, segments.size)
        speech.synthesizeToFiles(profile.copy(baseUrl = "https://other.example"), text)
        assertEquals(6, segments.size)
    }

    @Test
    fun `取消 DeepSeek 本次合成不缓存且不发下一段`() = runTest {
        val cache = Cache()
        val started = CompletableDeferred<Unit>()
        var calls = 0
        val speech = service(cache) {
            calls++
            started.complete(Unit)
            awaitCancellation()
        }
        val profile = VoiceProfile(
            id = "ds", protocol = VoiceProtocol.DeepSeek, apiKey = "key", maxCharsPerSegment = 3,
        )
        val job = launch { speech.synthesizeToFiles(profile, "需要拆成三段") }
        started.await()
        job.cancelAndJoin()
        assertTrue(cache.entries.isEmpty())
        assertEquals(1, calls)
    }
}
