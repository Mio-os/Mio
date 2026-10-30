package com.mine.minechat.core.network.voice

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * TTS 请求体纯函数单测（[buildTtsBody]）。
 *
 * 钉的是「最小请求 = 最大兼容」这条口径——它是 L1 能被任意 OpenAI 兼容层吃下的前提：
 * 多发一个这些服务不认的键，就可能整家 400；少发一个必需键，同样 400。
 *
 * 四键之外**一律不发**，其中两条最容易被「顺手加上」而翻车：
 * - `speed`：各家默认语速不同，发了会让同一文本在不同服务上听起来快慢不一；
 * - `instructions`：仅 gpt-4o-mini-tts 系支持，发给 tts-1 老模型直接 400。
 */
class TtsBodyTest {

    private fun body(
        model: String = "tts-1",
        voice: String = "alloy",
        text: String = "你好",
        format: String = "mp3",
    ) = buildTtsBody(model, voice, text, format)

    @Test
    fun `四键齐全，字段名符合 OpenAI 兼容契约`() {
        val b = body()
        assertEquals("tts-1", b["model"]?.jsonPrimitive?.contentOrNull)
        assertEquals("你好", b["input"]?.jsonPrimitive?.contentOrNull)
        assertEquals("alloy", b["voice"]?.jsonPrimitive?.contentOrNull)
        assertEquals("mp3", b["response_format"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `只发四键，不多发 speed 与 instructions`() {
        val keys = body().keys
        assertEquals(setOf("model", "input", "voice", "response_format"), keys) {
            "请求体必须恰好四键（多发键 = 部分兼容层直接 400），实际：$keys"
        }
        assertFalse("speed" in keys) { "speed 各家默认不同，发出去会让同一文本在不同服务上语速不一" }
        assertFalse("instructions" in keys) { "instructions 仅 gpt-4o-mini-tts 系支持，发给 tts-1 即 400" }
    }

    @Test
    fun `音色为空时不写该键，而不是写空串`() {
        val b = buildTtsBody("tts-1", "", "你好", "mp3")
        assertFalse("voice" in b.keys) { "空串在部分兼容层会被当成「查找名为空串的音色」而 400，宁可省略让服务端用默认" }
        assertNull(b["voice"])
        // 其余三键不受影响
        assertEquals("tts-1", b["model"]?.jsonPrimitive?.contentOrNull)
        assertEquals("你好", b["input"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `音色为纯空白同样省略`() {
        val b = buildTtsBody("tts-1", "   ", "你好", "mp3")
        assertFalse("voice" in b.keys)
    }

    @Test
    fun `格式由调用方决定并原样透传`() {
        // 兼容层对枚举容忍度不一（OpenAI 六种 / 硅基流动四种），故不在此处做白名单校验，
        // 由调用方决定——本层只保证透传不丢。
        assertEquals("wav", body(format = "wav")["response_format"]?.jsonPrimitive?.contentOrNull)
        assertEquals("pcm", body(format = "pcm")["response_format"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `长文本原样透传，本层不截断`() {
        // 上游有硬上限（OpenAI 4096 / 硅基流动 128000），但截断责任在调用方：
        // 静默截断会丢内容且用户无从知晓。本层只保证不吞字符。
        val long = "字".repeat(5000)
        val b = buildTtsBody("tts-1", "alloy", long, "mp3")
        assertEquals(long, b["input"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `特殊字符安全转义`() {
        // 文本里带引号/换行/反斜杠时必须由序列化层转义，不能破坏 JSON 结构
        val tricky = "他说：\"你好\"\n然后笑了\\"
        val b = body(text = tricky)
        val roundTrip = b["input"]?.jsonPrimitive?.contentOrNull
        assertEquals(tricky, roundTrip)
        // 序列化后仍是合法 JSON
        val encoded = b.toString()
        assertTrue(encoded.startsWith("{") && encoded.endsWith("}"))
        assertEquals(tricky, kotlinx.serialization.json.Json.parseToJsonElement(encoded)
            .jsonObject["input"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `JsonPrimitive 类型正确——input 是字符串不是数字`() {
        // 纯数字文本若被序列化成数字字面量，部分服务会按类型校验失败
        val b = buildTtsBody("tts-1", "alloy", "12345", "mp3")
        assertTrue(b["input"] is JsonPrimitive)
        assertEquals("12345", b["input"]?.jsonPrimitive?.contentOrNull)
    }
}
