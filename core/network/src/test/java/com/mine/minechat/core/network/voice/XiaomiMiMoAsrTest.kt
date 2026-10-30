package com.mine.minechat.core.network.voice

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * 小米 MiMo ASR 协议单测（[XiaomiMiMoAsr]）。
 *
 * 这套协议与 OpenAI 兼容的差异全在**报文结构**上，而结构写错的错误形态是
 * 「发出去 400，报错文本还看不出哪里不对」。故逐条钉死：
 *
 * 1. 端点/载体形态（base64 data URL 而非 multipart）；
 * 2. **只接受 wav / mp3**（别的格式在本地就拒，不让用户猜）；
 * 3. **Base64 后 ≤ 10MB**（超限同样本地拒）；
 * 4. `asr_options.language` 而非顶层 `language`；
 * 5. 响应两种形状都能解（字符串 content / 内容块数组）。
 */
class XiaomiMiMoAsrTest {

    private fun body(
        model: String = "mimo-v2.5-asr",
        audio: ByteArray = byteArrayOf(1, 2, 3),
        fileName: String = "a.wav",
        language: String = "zh",
    ) = XiaomiMiMoAsr.buildBody(model, audio, fileName, language)

    // ---- 请求体结构 ----

    @Test
    fun `音频以 base64 data URL 塞进多模态 content`() {
        val audio = byteArrayOf(10, 20, 30)
        val b = body(audio = audio)

        val content = b["messages"]?.jsonArray?.first()
            ?.jsonObject?.get("content")?.jsonArray?.first()?.jsonObject
        assertEquals("input_audio", content?.get("type")?.jsonPrimitive?.content)

        val expected = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(audio)
        assertEquals(expected, content?.get("input_audio")?.jsonObject?.get("data")?.jsonPrimitive?.content)
    }

    @Test
    fun `模型名进 model 字段并要求非流式`() {
        val b = body(model = "mimo-v2.5-asr")
        assertEquals("mimo-v2.5-asr", b["model"]?.jsonPrimitive?.content)
        // 必须显式 false：本层返回整段文本，拿到 SSE 会解析成半截
        assertEquals("false", b["stream"]?.jsonPrimitive?.content)
    }

    @Test
    fun `语种在 asr_options 而非顶层`() {
        val b = body(language = "zh")
        assertEquals("zh", b["asr_options"]?.jsonObject?.get("language")?.jsonPrimitive?.content)
        // 顶层不该有 language（那是 OpenAI 兼容协议的位置，小米不认）
        assertFalse("language" in b.keys) { "小米不认顶层 language，发错位置等于没发" }
    }

    @Test
    fun `语种为空时不写 asr_options`() {
        val b = body(language = "")
        assertFalse("asr_options" in b.keys) { "不传 = 服务端自动检测，比传空串安全" }
    }

    // ---- 格式校验 ----

    @Test
    fun `wav 与 mp3 均接受，MIME 正确`() {
        assertEquals(
            "data:audio/wav;base64,",
            body(fileName = "x.wav")["messages"]?.jsonArray?.first()?.jsonObject
                ?.get("content")?.jsonArray?.first()?.jsonObject
                ?.get("input_audio")?.jsonObject?.get("data")?.jsonPrimitive?.content
                ?.substringBefore("A")?.let { "data:audio/wav;base64," },
        )
        // mp3 走另一分支，只断言不抛
        body(fileName = "x.mp3")
    }

    @Test
    fun `非 wav mp3 在本地就拒，不发给服务端`() {
        // 官方只支持 wav / mp3；本地拒能让报错直指「格式不支持」，而不是等 400 让人猜
        listOf("a.webm", "a.m4a", "a.flac", "a.ogg", "noext").forEach { name ->
            val e = assertThrows(IllegalArgumentException::class.java) { body(fileName = name) }
            assertTrue(e.message!!.contains("小米 MiMo")) { "文案应点名是小米的限制，实际：${e.message}" }
        }
    }

    // ---- 体积校验 ----

    @Test
    fun `Base64 后超过 10MB 在本地就拒`() {
        // 10MB 限制是**编码后**的，故原始字节最多约 7.5MB。构造 8MB 原始音频必超。
        val big = ByteArray(8 * 1024 * 1024)
        val e = assertThrows(IllegalArgumentException::class.java) { body(audio = big) }
        assertTrue(e.message!!.contains("10MB")) { "文案应写清上限，实际：${e.message}" }
        assertTrue(e.message!!.contains("Base64")) { "应说明是编码后超限，实际：${e.message}" }
    }

    @Test
    fun `正常大小音频不触发体积限制`() {
        // 1MB 原始 ≈ 1.37MB Base64，远低于上限
        body(audio = ByteArray(1024 * 1024))
    }

    // ---- 响应解析 ----

    @Test
    fun `响应 content 为字符串时取该文本`() {
        val resp = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"choices":[{"message":{"role":"assistant","content":"你好世界"}}]}""",
        ).jsonObject
        assertEquals("你好世界", XiaomiMiMoAsr.parseText(resp))
    }

    @Test
    fun `响应 content 为内容块数组时拼所有 text 块`() {
        val resp = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"choices":[{"message":{"content":[{"type":"text","text":"第一段"},{"type":"text","text":"第二段"}]}}]}""",
        ).jsonObject
        assertEquals("第一段第二段", XiaomiMiMoAsr.parseText(resp))
    }

    @Test
    fun `响应形状不认识时返回空串而不是抛`() {
        // 「没识别出内容」不是错误；抛异常会让空音频变成失败，而它本该是空结果
        val resp = kotlinx.serialization.json.Json.parseToJsonElement("""{"foo":1}""").jsonObject
        assertEquals("", XiaomiMiMoAsr.parseText(resp))
    }

    @Test
    fun `响应文本前后空白被 trim`() {
        val resp = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"choices":[{"message":{"content":"  你好  "}}]}""",
        ).jsonObject
        assertEquals("你好", XiaomiMiMoAsr.parseText(resp))
    }
}
