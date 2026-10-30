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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 合成编排单测（[SpeechService]）。
 *
 * 编排层是**把四个互不相识的件串起来**的地方，它的价值全在「串法」：
 * 配错了要给出能指向配置页的文案、分段要真的生效、缓存要真的省下请求、
 * 失败要整体失败而不是产出半截。这些都不该靠真机试。
 *
 * 用 fake 而非 mock 框架：三个依赖的接口都很窄，手写 fake 更直白，
 * 也顺带把「接口是否够用」验证一遍（写 fake 时若发现要泄露实现细节，说明接口设计有问题）。
 */
class SpeechServiceTest {

    // ---- fakes ----

    private class FakeTts(
        private val respond: (text: String) -> ByteArray = { it.toByteArray() },
    ) : TtsRepository {
        val calls = mutableListOf<String>()
        override suspend fun synthesize(
            provider: Provider,
            modelName: String,
            voice: String,
            text: String,
            responseFormat: String,
        ): ByteArray {
            calls += text
            return respond(text)
        }
    }

    private class FakeAsr(
        private val reply: String = "识别结果",
    ) : AsrRepository {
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

    private class FakeCache : SpeechSoundCache {
        val store = mutableMapOf<String, ByteArray>()
        var reads = 0
        override suspend fun read(key: String): ByteArray? {
            reads++
            return store[key]
        }
        override suspend fun write(key: String, audio: ByteArray) {
            store[key] = audio
        }
    }

    // ---- fixtures ----

    private val provider = Provider(
        id = "p1",
        name = "test",
        type = ProviderType.OpenAI,
        baseUrl = "https://api.example.com/v1",
        apiKey = "sk-test",
    )

    private fun settings(maxChars: Int = 3000) = VoiceSettings(
        ttsProviderId = "p1",
        ttsModel = "tts-1",
        ttsVoice = "alloy",
        ttsFormat = "mp3",
        ttsMaxCharsPerSegment = maxChars,
    )

    private fun service(
        tts: FakeTts = FakeTts(),
        s: VoiceSettings = settings(),
        providers: Map<String, Provider> = mapOf("p1" to provider),
        cache: FakeCache? = null,
        asr: FakeAsr = FakeAsr(),
    ) = SpeechService(tts, asr, FakeSettings(s), FakeProviders(providers), cache)

    // ---- 正常路径 ----

    @Test
    fun `短文本一段合成，产出单段结果`() = runTest {
        val tts = FakeTts()
        val result = service(tts).synthesize("你好")
        assertEquals(1, result.segments.size)
        assertEquals("你好", result.segments[0].text)
        assertEquals(0, result.segments[0].segmentIndex)
        assertEquals(2, result.totalChars)
        assertEquals(listOf("你好"), tts.calls)
    }

    @Test
    fun `长文本按配置上限分段，逐段请求且段序连续`() = runTest {
        val tts = FakeTts()
        val text = "字".repeat(250)
        val result = service(tts, settings(maxChars = 100)).synthesize(text)

        assertEquals(3, result.segments.size)
        assertEquals(listOf(0, 1, 2), result.segments.map { it.segmentIndex }) { "段序号必须连续从 0 起" }
        assertEquals(text, result.segments.joinToString("") { it.text }) { "分段后拼回必须等于原文" }
        assertEquals(3, tts.calls.size) { "应逐段发请求，而不是一次性发全文" }
    }

    @Test
    fun `空白文本不发请求，返回空结果`() = runTest {
        val tts = FakeTts()
        val result = service(tts).synthesize("   ")
        assertTrue(result.isEmpty)
        assertTrue(tts.calls.isEmpty()) { "空文本不该发请求（多数服务会 400）" }
    }

    @Test
    fun `进度回调按顺序报告分段与逐段完成`() = runTest {
        val events = mutableListOf<SpeechProgress>()
        service(FakeTts(), settings(maxChars = 10)).synthesize("一二三四五六七八九十甲乙") { events += it }

        val segmented = events.filterIsInstance<SpeechProgress.Segmented>().single()
        assertEquals(2, segmented.segmentCount)

        val ready = events.filterIsInstance<SpeechProgress.SegmentReady>()
        assertEquals(2, ready.size)
        assertEquals(listOf(0, 1), ready.map { it.segmentIndex })
        assertEquals(listOf(1, 2), ready.map { it.completed })
        assertTrue(ready.all { it.total == 2 })
    }

    @Test
    fun `流式版本逐段吐出，不聚合成整包`() = runTest {
        val text = "字".repeat(250)
        val segments = service(FakeTts(), settings(maxChars = 100)).synthesizeStream(text).toList()

        assertEquals(3, segments.size)
        assertEquals(text, segments.joinToString("") { it.text })
        assertEquals(listOf(0, 1, 2), segments.map { it.segmentIndex })
    }

    // ---- 缓存 ----

    @Test
    fun `缓存命中时不再请求，且第二次读缓存`() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        val svc = service(tts, cache = cache)

        svc.synthesize("你好")
        assertEquals(1, tts.calls.size) { "首次应请求" }

        svc.synthesize("你好")
        assertEquals(1, tts.calls.size) { "第二次应命中缓存，不再请求" }
        assertTrue(cache.reads >= 2)
    }

    @Test
    fun `换音色后缓存不命中，重新请求`() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()

        service(tts, s = settings(), cache = cache).synthesize("你好")
        service(
            tts,
            s = settings().copy(ttsVoice = "nova"),
            cache = cache,
        ).synthesize("你好")

        assertEquals(2, tts.calls.size) { "换音色必须重新合成（否则用户听到旧声音）" }
    }

    // ---- 失败语义 ----

    @Test
    fun `未配置时给出指向配置页的可行动文案`() = runTest {
        val e = runCatching {
            service(FakeTts(), s = VoiceSettings()).synthesize("你好")
        }.exceptionOrNull()

        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("语音")) { "文案应指向语音配置页，实际：${e.message}" }
        assertTrue(e.message!!.contains("配置")) { "文案应说明是配置问题，实际：${e.message}" }
    }

    @Test
    fun `提供商被删后引用悬空，给出可行动文案而非裸崩溃`() = runTest {
        val e = runCatching {
            service(FakeTts(), providers = emptyMap()).synthesize("你好")
        }.exceptionOrNull()

        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("已删除")) { "文案应说明引用悬空，实际：${e.message}" }
    }

    @Test
    fun `某段合成失败则整体失败，不产出半截结果`() = runTest {
        // 第二段抛异常：整体必须失败——静默产出「只有第一段」会让上层以为念完了
        var n = 0
        val tts = FakeTts { text -> if (++n == 2) error("boom") else text.toByteArray() }
        val e = runCatching {
            service(tts, settings(maxChars = 10)).synthesize("一二三四五六七八九十甲乙")
        }.exceptionOrNull()

        assertTrue(e != null) { "中途失败必须抛出，不能返回半截" }
        assertTrue(e!!.message!!.contains("boom"))
    }

    @Test
    fun `失败段不写缓存，重试会重新请求`() = runTest {
        val cache = FakeCache()
        var n = 0
        val tts = FakeTts { text -> if (++n == 1) error("boom") else text.toByteArray() }
        val svc = service(tts, settings(maxChars = 10), cache = cache)

        runCatching { svc.synthesize("一二三四五六七八九十甲乙") }
        val before = tts.calls.size
        assertTrue(cache.store.isEmpty()) { "失败段不该写缓存" }

        // 第二次应重新跑（不是读到半截产物）
        svc.synthesize("一二三四五六七八九十甲乙")
        assertTrue(tts.calls.size > before) { "失败后重试必须重新请求" }
    }
}
