package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

// 验证 PluginVoiceApiImpl 自动选用已启用配置完成 TTS 合成与 ASR 转写。
class PluginVoiceApiImplTest {

    @Test
    fun `profiles、TTS 合成与 ASR 转写闭环正常`() = runBlocking {
        val ttsProfile = VoiceProfile(
            id = "p-tts", name = "默认 TTS", kind = VoiceKind.TTS, protocol = VoiceProtocol.OpenAICompat,
            baseUrl = "https://api.test/v1", apiKey = "sk-test", model = "tts-1", voice = "alloy", enabled = true,
        )
        val asrProfile = VoiceProfile(
            id = "p-asr", name = "默认 ASR", kind = VoiceKind.ASR, protocol = VoiceProtocol.OpenAICompat,
            baseUrl = "https://api.test/v1", apiKey = "sk-test", model = "whisper-1", enabled = true,
        )
        val api = PluginVoiceApiImpl(
            profiles = object : VoiceProfilesRepository {
                override val profiles: Flow<List<VoiceProfile>> = flowOf(listOf(ttsProfile, asrProfile))
                override suspend fun save(profiles: List<VoiceProfile>) = Unit
            },
            tts = object : TtsRepository {
                override suspend fun synthesize(
                    provider: Provider, modelName: String, voice: String, text: String,
                    responseFormat: String, protocol: VoiceProtocol, instruction: String,
                ): ByteArray = "$modelName:$voice:$text".toByteArray()
            },
            asr = object : AsrRepository {
                override suspend fun transcribe(
                    provider: Provider, modelName: String, audio: ByteArray, fileName: String,
                    language: String, prompt: String, protocol: VoiceProtocol,
                ): String = "识别(${audio.size},$fileName)"
            },
        )

        assertEquals(2, api.listProfiles().size)
        val ttsRes = api.synthesize(PluginTtsInput(text = "你好"))
        assertEquals("audio/mpeg", ttsRes.mime)
        assertEquals("tts-1:alloy:你好", String(Base64.getDecoder().decode(ttsRes.base64)))

        val asrRes = api.transcribe(PluginAsrInput(audioBase64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4)), fileName = "v.ogg"))
        assertEquals("识别(4,v.ogg)", asrRes.text)
        assertTrue(api.listProfiles().all { it.ready })
    }
}
