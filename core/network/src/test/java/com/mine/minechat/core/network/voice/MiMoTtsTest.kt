package com.mine.minechat.core.network.voice

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

// MiMo TTS 请求体/响应解析契约：chat/completions 形态。
// 官方 speech-synthesis-v2.5 硬规则：合成目标文本必须住 role=assistant；user 是可选指令位。
class MiMoTtsTest {

    @Test
    fun `目标文本住 assistant 消息，绝不落 user`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "Chloe", "你好世界", "wav").toString()

        assertTrue(body.contains("\"role\":\"assistant\""), "目标文本必须在 assistant 消息里")
        assertTrue(body.contains("你好世界"), "目标文本本身不能丢")
        assertFalse(body.contains("\"role\":\"user\""), "无指令时不该出现 user 消息")
    }

    @Test
    fun `无指令时 messages 只有一条 assistant`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "Chloe", "你好", "wav").toString()
        assertEquals(1, Regex("\"role\"").findAll(body).count(), "只有一条消息：$body")
    }

    @Test
    fun `有指令时 user 在前、assistant 在后，两者内容各归各`() {
        val body = buildMiMoTtsBody(
            modelName = "mimo-v2.5-tts-voicedesign",
            voice = "",
            text = "Yes, I had a sandwich.",
            responseFormat = "wav",
            instruction = "Give me a young male tone.",
        ).toString()

        val userAt = body.indexOf("\"role\":\"user\"")
        val assistantAt = body.indexOf("\"role\":\"assistant\"")
        assertTrue(userAt >= 0 && assistantAt > userAt, "user 指令必须在 assistant 目标文本之前：$body")
        assertTrue(body.substring(userAt, assistantAt).contains("Give me a young male tone."), "指令住 user")
        assertTrue(body.substring(assistantAt).contains("Yes, I had a sandwich."), "目标文本住 assistant")
    }

    @Test
    fun `音色与格式进顶层 audio 键，不占 messages`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "Chloe", "你好", "wav").toString()

        assertTrue(body.contains("\"audio\"") && body.contains("\"voice\":\"Chloe\"") && body.contains("\"format\":\"wav\""))
        assertFalse(body.contains("\"input\""), "input 是 /audio/speech 的键，发给 MiMo 无效")
        assertFalse(body.contains("\"response_format\""), "response_format 同上")
    }

    @Test
    fun `音色为空省略 voice 键走服务端默认`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "", "你好", "wav").toString()
        assertFalse(body.contains("\"voice\""), "空串会被当「查找名为空串的音色」，必须整键省略")
        assertTrue(body.contains("\"format\":\"wav\""), "格式不能省——容器由调用方决定")
    }

    @Test
    fun `显式非流式：本层按整包 base64 取音频`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "Chloe", "你好", "wav").toString()
        assertTrue(body.contains("\"stream\":false"), "流式会给 SSE 分片，被当坏 JSON")
    }

    @Test
    fun `响应解析取 choices0 message audio data 并解 base64`() {
        val audio = byteArrayOf(1, 2, 3, 4)
        val json = """{"choices":[{"message":{"audio":{"data":"${Base64.getEncoder().encodeToString(audio)}"}}}]}"""

        assertArrayEquals(audio, parseMiMoTtsAudio(json.toByteArray()))
    }

    @Test
    fun `响应不是 JSON 给可读错误`() {
        val e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) {
            parseMiMoTtsAudio("<html>Bad Gateway</html>".toByteArray())
        }
        assertTrue(e.message!!.contains("不是 JSON"))
    }

    @Test
    fun `响应缺音频字段给可读错误而不是把 JSON 当音频`() {
        val e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) {
            parseMiMoTtsAudio("""{"choices":[{"message":{"content":"hi"}}]}""".toByteArray())
        }
        assertTrue(e.message!!.contains("缺音频字段"))
    }

    @Test
    fun `base64 非法给可读错误`() {
        val e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) {
            parseMiMoTtsAudio("""{"choices":[{"message":{"audio":{"data":"!!!not-base64!!!"}}}]}""".toByteArray())
        }
        assertTrue(e.message!!.contains("base64"))
    }

    @Test
    fun `两个协议默认 TTS 格式各归各：OpenAI 兼容 mp3、MiMo wav`() {
        assertEquals("mp3", com.mine.minechat.core.model.VoiceProtocol.OpenAICompat.defaultTtsFormat)
        assertEquals("wav", com.mine.minechat.core.model.VoiceProtocol.MiMo.defaultTtsFormat)
    }
}