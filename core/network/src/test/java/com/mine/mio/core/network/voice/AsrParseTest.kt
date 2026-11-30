package com.mine.mio.core.network.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// ASR 响应解析单测：本层不传 response_format，解析须同时吃下 JSON 与纯文本两种形态
class AsrParseTest {

    @Test
    fun `JSON 形态取 text 字段`() {
        assertEquals("你好世界", parseOpenAiCompatTranscription("""{"text":"你好世界"}"""))
    }

    @Test
    fun `verbose_json 形态也取 text 字段`() {
        // verbose_json 多了 segments/language/duration，但只要 text
        val raw = """{"task":"transcribe","language":"zh","duration":2.5,"text":"这是测试","segments":[]}"""
        assertEquals("这是测试", parseOpenAiCompatTranscription(raw))
    }

    @Test
    fun `纯文本形态原样返回`() {
        assertEquals("这是纯文本结果", parseOpenAiCompatTranscription("这是纯文本结果"))
    }

    @Test
    fun `文本前后空白被 trim`() {
        assertEquals("hi", parseOpenAiCompatTranscription("  hi  "))
        assertEquals("你好", parseOpenAiCompatTranscription("""{"text":"  你好  "}"""))
    }

    @Test
    fun `空响应返回空串而非抛异常`() {
        // 「没听到声音」不是错误，服务端可能回空
        assertEquals("", parseOpenAiCompatTranscription(""))
        assertEquals("", parseOpenAiCompatTranscription("   "))
    }

    @Test
    fun `JSON 里没有 text 字段时退化当纯文本`() {
        // 某些网关回 {"error":...} 但 HTTP 200：原样给用户看，比吞掉好
        val raw = """{"code":20012,"message":"bad"}"""
        assertEquals(raw, parseOpenAiCompatTranscription(raw))
    }

    @Test
    fun `JSON 语法错误时退化当纯文本`() {
        // 残缺 JSON / 半截响应：不抛，让用户看到内容
        assertEquals("""{"text":"未闭合""", parseOpenAiCompatTranscription("""{"text":"未闭合"""))
    }

    @Test
    fun `text 为 null 时退化当纯文本`() {
        val raw = """{"text":null}"""
        assertEquals(raw, parseOpenAiCompatTranscription(raw))
    }

    @Test
    fun `文件名缺扩展名时补 wav`() {
        // Multipart 要求带扩展名；缺时补兼容面最广的 wav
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
