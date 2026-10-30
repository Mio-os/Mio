package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.domain.repository.VoiceSettingsRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 语音识别编排单测（[SpeechService.transcribe]）。
 *
 * 与合成侧的测试分成两个文件（守单 .kt 300 行硬门），但共用同一套 fake 形状。
 *
 * 这里钉的是**两个方向互不干扰**这条容易退化的性质：TTS 与 ASR 各自有独立的
 * `*Ready` 判据与独立的配置字段，任何一处「顺手复用另一个的配置」都会让用户
 * 只配了合成却以为识别也能用。
 */
class SpeechTranscribeTest {

    // ---- fakes（与 SpeechServiceTest 同形，各文件自持以守行数门） ----

    private class FakeAsr(private val reply: String = "识别结果") : AsrRepository {
        val calls = mutableListOf<String>()
        override suspend fun transcribe(
            provider: Provider,
            modelName: String,
            audio: ByteArray,
            fileName: String,
            language: String,
            prompt: String,
        ): String {
            calls += fileName
            return reply
        }
    }

    private class FakeTts : TtsRepository {
        override suspend fun synthesize(
            provider: Provider,
            modelName: String,
            voice: String,
            text: String,
            responseFormat: String,
        ): ByteArray = text.toByteArray()
    }

    private class FakeSettings(private val initial: VoiceSettings) : VoiceSettingsRepository {
        override val settings: Flow<VoiceSettings> = flowOf(initial)
        override suspend fun setTtsProvider(providerId: String) = Unit
        override suspend fun setTtsModel(model: String) = Unit
        override suspend fun setTtsVoice(voice: String) = Unit
        override suspend fun setTtsFormat(format: String) = Unit
        override suspend fun setTtsMaxChars(raw: Int) = Unit
        override suspend fun setAsrProvider(providerId: String) = Unit
        override suspend fun setAsrModel(model: String) = Unit
    }

    private class FakeProviders(private val map: Map<String, Provider>) : ProviderRepository {
        override val providers: Flow<List<Provider>> = MutableStateFlow(map.values.toList())
        override suspend fun getById(id: String): Provider? = map[id]
        override suspend fun upsert(provider: Provider) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun reorder(orderedIds: List<String>) = Unit
    }

    private val provider = Provider(
        id = "p1",
        name = "test",
        type = ProviderType.OpenAI,
        baseUrl = "https://api.example.com/v1",
        apiKey = "sk-test",
    )

    private fun asrSettings() = VoiceSettings(asrProviderId = "p1", asrModel = "whisper-1")

    private fun ttsSettings() = VoiceSettings(
        ttsProviderId = "p1",
        ttsModel = "tts-1",
        ttsVoice = "alloy",
    )

    private fun service(
        s: VoiceSettings,
        providers: Map<String, Provider> = mapOf("p1" to provider),
        asr: FakeAsr = FakeAsr(),
    ) = SpeechService(FakeTts(), asr, FakeSettings(s), FakeProviders(providers), null)

    @Test
    fun `正常路径：取配置到解析提供商到交给仓库`() = runTest {
        val asr = FakeAsr("你好世界")
        assertEquals("你好世界", service(asrSettings(), asr = asr).transcribe(ByteArray(8)))
        assertEquals(1, asr.calls.size)
    }

    @Test
    fun `未配置时文案指向配置页`() = runTest {
        val e = runCatching { service(VoiceSettings()).transcribe(ByteArray(8)) }.exceptionOrNull()

        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("语音识别")) { "文案应指明是语音识别，实际：${e.message}" }
        assertTrue(e.message!!.contains("配置")) { "文案应指向配置页，实际：${e.message}" }
    }

    @Test
    fun `引用悬空给出已删除可行动文案`() = runTest {
        val e = runCatching {
            service(asrSettings(), providers = emptyMap()).transcribe(ByteArray(8))
        }.exceptionOrNull()

        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("已删除")) { "文案应说明引用悬空，实际：${e.message}" }
    }

    @Test
    fun `两个方向的配置互不干扰`() = runTest {
        // 只配了 ASR ⇒ TTS 仍应报未配置
        val ttsErr = runCatching { service(asrSettings()).synthesize("你好") }.exceptionOrNull()
        assertTrue(ttsErr is IllegalStateException)
        assertTrue(ttsErr!!.message!!.contains("语音合成"))

        // 只配了 TTS ⇒ ASR 仍应报未配置
        val asrErr = runCatching { service(ttsSettings()).transcribe(ByteArray(8)) }.exceptionOrNull()
        assertTrue(asrErr is IllegalStateException)
        assertTrue(asrErr!!.message!!.contains("语音识别"))
    }
}
