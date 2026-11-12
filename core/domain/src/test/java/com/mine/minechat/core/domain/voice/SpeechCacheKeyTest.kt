package com.mine.minechat.core.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 语音缓存键单测：钉死每个因子都入键（不多不少），避免静默串音或永不命中。
class SpeechCacheKeyTest {

    private fun key(
        text: String = "你好",
        providerId: String = "p1",
        model: String = "tts-1",
        voice: String = "alloy",
        format: String = "mp3",
        maxChars: Int = 3000,
        instruction: String = "",
    ) = SpeechCacheKey.of(text, providerId, model, voice, format, maxChars, instruction)

    @Test
    fun `同配置同文本得到同键（缓存能命中）`() {
        assertEquals(key(), key())
    }

    @Test
    fun `定长十六进制，可直接当文件名`() {
        val k = key()
        assertEquals(16, k.length)
        assertTrue(k.all { it in "0123456789abcdef" }) { "不是纯十六进制：$k" }
    }

    @Test
    fun `原文变一个字符就换键`() {
        assertNotEquals(key(text = "你好"), key(text = "你好啊"))
    }

    @Test
    fun `换提供商换键`() {
        // 不同提供商音色完全不同，复用旧音频会是「别人的声音」
        assertNotEquals(key(providerId = "p1"), key(providerId = "p2"))
    }

    @Test
    fun `换模型换键`() {
        assertNotEquals(key(model = "tts-1"), key(model = "tts-1-hd"))
    }

    @Test
    fun `换音色换键`() {
        // 最容易漏的一条：漏了它用户换音色后听到的还是旧声音
        assertNotEquals(key(voice = "alloy"), key(voice = "nova"))
    }

    @Test
    fun `换格式换键`() {
        // mp3 与 wav 是不同字节，混用会让播放器拿错容器解析失败
        assertNotEquals(key(format = "mp3"), key(format = "wav"))
    }

    @Test
    fun `换分段上限换键`() {
        // 上限影响切分位置，同样的原文会切出不同的段落，产物不同
        assertNotEquals(key(maxChars = 3000), key(maxChars = 1000))
    }

    @Test
    fun `换风格指令换键`() {
        // 指令改了 = 同一个音色要演出不同的语气，复用旧音频等于指令没生效
        assertNotEquals(key(instruction = ""), key(instruction = "温柔低语"))
    }

    @Test
    fun `各因子用分隔符隔开，避免拼接歧义`() {
        // 不隔开时 "ab"+"c" 与 "a"+"bc" 会算出同键（张冠李戴）
        assertNotEquals(
            SpeechCacheKey.of("ab", "c", "m", "v", "mp3", 100),
            SpeechCacheKey.of("a", "bc", "m", "v", "mp3", 100),
        )
    }

    @Test
    fun `空音色也是合法输入`() {
        // 音色可空（走服务端默认），不应抛异常
        val k = key(voice = "")
        assertEquals(16, k.length)
        assertNotEquals(k, key(voice = "alloy"))
    }
}
