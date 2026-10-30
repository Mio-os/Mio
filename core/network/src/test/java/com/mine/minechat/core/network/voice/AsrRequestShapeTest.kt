package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * ASR **协议形态表**单测（[AsrRequestShape] + [AudioRule] + 响应解析）。
 *
 * 这套测试守的是「抽象是否成立」：协议只声明位置，拼装交给共用积木。
 * 若有人退回到「每家一个手写 object」，本文件的用例仍会跑（它们只看最终字节），
 * 但 [of] 的单测会立刻暴露「表里少了一项」。
 */
class AsrRequestShapeTest {

    private fun bodyText(shape: AsrRequestShape, fileName: String = "a.wav", language: String = "zh"): String {
        val buffer = Buffer()
        shape.body("m", byteArrayOf(1, 2, 3), fileName, language, "").writeTo(buffer)
        return buffer.readUtf8()
    }

    // ---- 协议表 ----

    @Test
    fun `协议表覆盖所有支持 ASR 的协议`() {
        // 反向钉住：新增协议后若忘了在 of() 里登记，这里会红
        VoiceProtocol.entries.forEach { p ->
            val shape = AsrRequestShape.of(p)
            if (shape == null) {
                assertFalse(p.supports(com.mine.minechat.core.model.VoiceKind.ASR)) {
                    "协议 ${p.name} 声称支持 ASR 却没在 AsrRequestShape.of() 里登记"
                }
            } else {
                assertTrue(p.supports(com.mine.minechat.core.model.VoiceKind.ASR)) {
                    "协议 ${p.name} 在 of() 里有形态，但 supports(ASR) 是 false——两处口径矛盾"
                }
            }
        }
    }

    @Test
    fun `OpenAI 兼容走 multipart，小米走 chat completions`() {
        assertTrue(AsrRequestShape.of(VoiceProtocol.OpenAICompat) is AsrRequestShape.MultipartFile)
        assertTrue(AsrRequestShape.of(VoiceProtocol.XiaomiMiMo) is AsrRequestShape.MultimodalBase64)
    }

    @Test
    fun `两个协议的端点路径各自正确`() {
        assertEquals("/audio/transcriptions", AsrRequestShape.of(VoiceProtocol.OpenAICompat)!!.path)
        assertEquals("/chat/completions", AsrRequestShape.of(VoiceProtocol.XiaomiMiMo)!!.path)
    }

    // ---- multipart 形态 ----

    @Test
    fun `multipart 形态发 file 与 model 分片`() {
        val text = bodyText(AsrRequestShape.MultipartFile())
        assertTrue(text.contains("name=\"file\""))
        assertTrue(text.contains("filename=\"a.wav\""))
        assertTrue(text.contains("name=\"model\""))
    }

    @Test
    fun `multipart 形态空语种不放该分片`() {
        val text = bodyText(AsrRequestShape.MultipartFile(), language = "")
        assertFalse(text.contains("name=\"language\"")) { "空值分片在部分兼容层会 400" }
    }

    // ---- base64 多模态形态 ----

    @Test
    fun `小米形态音频以 base64 data URL 进多模态 content`() {
        val audio = byteArrayOf(10, 20, 30)
        val buffer = Buffer()
        AsrRequestShape.MultimodalBase64().body("m", audio, "a.wav", "zh", "").writeTo(buffer)
        val json = kotlinx.serialization.json.Json.parseToJsonElement(buffer.readUtf8()).jsonObject

        val data = json["messages"]?.jsonArray?.first()?.jsonObject
            ?.get("content")?.jsonArray?.first()?.jsonObject
            ?.get("input_audio")?.jsonObject?.get("data")?.jsonPrimitive?.content

        assertEquals("data:audio/wav;base64," + Base64.getEncoder().encodeToString(audio), data)
    }

    @Test
    fun `小米形态语种在 asr_options 而非顶层`() {
        val buffer = Buffer()
        AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.wav", "zh", "").writeTo(buffer)
        val json = kotlinx.serialization.json.Json.parseToJsonElement(buffer.readUtf8()).jsonObject

        assertEquals("zh", json["asr_options"]?.jsonObject?.get("language")?.jsonPrimitive?.content)
        assertFalse("language" in json.keys) { "小米不认顶层 language，发错位置等于没发" }
    }

    @Test
    fun `小米形态显式非流式`() {
        val buffer = Buffer()
        AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.wav", "", "").writeTo(buffer)
        val json = kotlinx.serialization.json.Json.parseToJsonElement(buffer.readUtf8()).jsonObject
        assertEquals("false", json["stream"]?.jsonPrimitive?.content) { "拿到 SSE 会解析成半截" }
    }

    // ---- 音频准入 ----

    @Test
    fun `小米形态只收 wav 与 mp3`() {
        assertThrows(IllegalArgumentException::class.java) {
            AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.webm", "", "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.m4a", "", "")
        }
        // wav / mp3 不抛
        AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.wav", "", "")
        AsrRequestShape.MultimodalBase64().body("m", byteArrayOf(1), "a.mp3", "", "")
    }

    @Test
    fun `小米形态 Base64 后超限本地就拒`() {
        val big = ByteArray(8 * 1024 * 1024)
        val e = assertThrows(IllegalArgumentException::class.java) {
            AsrRequestShape.MultimodalBase64().body("m", big, "a.wav", "", "")
        }
        assertTrue(e.message!!.contains("10MB"))
    }

    @Test
    fun `音频准入规则对 MIME 映射正确`() {
        val rule = AudioRule(listOf("wav", "mp3"))
        assertEquals("audio/wav", rule.requireMime("x.WAV"), "扩展名大小写不敏感")
        assertEquals("audio/mpeg", rule.requireMime("x.mp3"))
    }

    @Test
    fun `音频准入规则拒绝白名单外格式`() {
        val rule = AudioRule(listOf("wav", "mp3"))
        assertThrows(IllegalArgumentException::class.java) { rule.requireMime("x.flac") }
        assertThrows(IllegalArgumentException::class.java) { rule.requireMime("noext") }
    }

    // ---- 语种折算 ----

    @Test
    fun `小米语种折算到 auto zh en 三档`() {
        assertEquals("zh", normalizeLanguage(VoiceProtocol.XiaomiMiMo, "zh-CN"))
        assertEquals("zh", normalizeLanguage(VoiceProtocol.XiaomiMiMo, "zh"))
        assertEquals("en", normalizeLanguage(VoiceProtocol.XiaomiMiMo, "en-US"))
        assertEquals("auto", normalizeLanguage(VoiceProtocol.XiaomiMiMo, "yue"))
        assertEquals("auto", normalizeLanguage(VoiceProtocol.XiaomiMiMo, ""))
    }

    @Test
    fun `OpenAI 兼容语种原样透传`() {
        // 它接受更宽的 ISO-639-1，不该被我们收窄
        assertEquals("zh-CN", normalizeLanguage(VoiceProtocol.OpenAICompat, "zh-CN"))
        assertEquals("yue", normalizeLanguage(VoiceProtocol.OpenAICompat, "yue"))
    }

    // ---- 响应解析 ----

    @Test
    fun `小米响应 content 为字符串`() {
        val raw = """{"choices":[{"message":{"content":"你好"}}]}"""
        assertEquals("你好", parseAsrResponse(VoiceProtocol.XiaomiMiMo, raw))
    }

    @Test
    fun `小米响应 content 为内容块数组`() {
        val raw = """{"choices":[{"message":{"content":[{"type":"text","text":"甲"},{"type":"text","text":"乙"}]}}]}"""
        assertEquals("甲乙", parseAsrResponse(VoiceProtocol.XiaomiMiMo, raw))
    }

    @Test
    fun `小米响应形状不认识时返回空串而非抛`() {
        assertEquals("", parseAsrResponse(VoiceProtocol.XiaomiMiMo, """{"foo":1}"""))
    }

    @Test
    fun `OpenAI 兼容响应两种形态都能解`() {
        assertEquals("你好", parseAsrResponse(VoiceProtocol.OpenAICompat, """{"text":"你好"}"""))
        assertEquals("纯文本", parseAsrResponse(VoiceProtocol.OpenAICompat, "纯文本"))
    }
}
