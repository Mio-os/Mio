package com.mine.minechat.core.network.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * ASR 响应解析纯函数单测（[parseTranscription] / [fixExtensionHint]）。
 *
 * 为什么要「嗅探」而不是读 `response_format` 字段：OpenAI 兼容接口五种格式里
 * 各家**默认值不同**（OpenAI 默认 `json`、部分兼容层默认 `text`），而本层刻意不传该参数
 * （传了就要赌这一家认哪个枚举值）。于是解析必须同时吃下 JSON 与纯文本两种形态。
 */
class AsrParseTest {

    @Test
    fun `JSON 形态取 text 字段`() {
        assertEquals("你好世界", parseTranscription("""{"text":"你好世界"}"""))
    }

    @Test
    fun `verbose_json 形态也取 text 字段`() {
        // verbose_json 多了 segments/language/duration，但我们只要 text
        val raw = """{"task":"transcribe","language":"zh","duration":2.5,"text":"这是测试","segments":[]}"""
        assertEquals("这是测试", parseTranscription(raw))
    }

    @Test
    fun `纯文本形态原样返回`() {
        assertEquals("这是纯文本结果", parseTranscription("这是纯文本结果"))
    }

    @Test
    fun `文本前后空白被 trim`() {
        assertEquals("hi", parseTranscription("  hi  "))
        assertEquals("你好", parseTranscription("""{"text":"  你好  "}"""))
    }

    @Test
    fun `空响应返回空串而非抛异常`() {
        // 「没听到声音」不是错误，服务端可能回空
        assertEquals("", parseTranscription(""))
        assertEquals("", parseTranscription("   "))
    }

    @Test
    fun `JSON 里没有 text 字段时退化当纯文本`() {
        // 某些网关回 {"error":...} 但 HTTP 200；此时原样给用户看，比吞掉好
        val raw = """{"code":20012,"message":"bad"}"""
        assertEquals(raw, parseTranscription(raw))
    }

    @Test
    fun `JSON 语法错误时退化当纯文本`() {
        // 残缺 JSON / 半截响应：不能抛，要让用户看到内容
        assertEquals("""{"text":"未闭合""", parseTranscription("""{"text":"未闭合"""))
    }

    @Test
    fun `text 为 null 时退化当纯文本`() {
        val raw = """{"text":null}"""
        assertEquals(raw, parseTranscription(raw))
    }

    @Test
    fun `文件名缺扩展名时补 wav`() {
        // Multipart 要求带扩展名（服务端据此判格式）；缺时补 wav 而非 mp3——
        // wav 兼容面最广，猜它更不容易让服务端按错误解码器解
        assertEquals("audio.wav", "audio".fixExtensionHint())
        assertEquals("recording.wav", "recording".fixExtensionHint())
    }

    @Test
    fun `文件名已带扩展名时原样保留`() {
        assertEquals("audio.mp3", "audio.mp3".fixExtensionHint())
        assertEquals("x.m4a", "x.m4a".fixExtensionHint())
        assertEquals("a.b.wav", "a.b.wav".fixExtensionHint())
    }
}
