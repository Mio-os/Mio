package com.mine.minechat.core.network.voice

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * MiMo TTS 请求体/响应解析纯函数契约（2026-11-04，官方文档 `mimo-v2.5-tts`）。
 *
 * MiMo 不是 `/audio/speech` 四键——是 **chat/completions**：文本进 `messages[0](user)`、
 * 音色/容器收进顶层 `audio` 键、响应 = `choices[0].message.audio.data` base64。
 * 写错位置（拿四键发过去）服务端不会报「格式不对」，只会 400 或空转。
 */
class MiMoTtsTest {

    @Test
    fun `请求体是 chat 形态：文本进 user message，音色与格式进顶层 audio 键`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "Chloe", "你好世界", "wav").toString()

        assertTrue(body.contains("\"role\":\"user\"") && body.contains("你好世界"), "文本必须住 messages[0].content")
        assertTrue(body.contains("\"audio\"") && body.contains("\"voice\":\"Chloe\"") && body.contains("\"format\":\"wav\""))
        assertFalse(body.contains("\"input\""), "input 是 /audio/speech 的键，发给 MiMo 无效")
        assertFalse(body.contains("\"response_format\""), "response_format 同上")
        assertFalse(body.contains("\"stream\""), "非流式整段取回，不带 stream")
    }

    @Test
    fun `音色为空省略 voice 键走服务端默认`() {
        val body = buildMiMoTtsBody("mimo-v2.5-tts", "", "你好", "wav").toString()
        assertFalse(body.contains("\"voice\""), "空串会被当「查找名为空串的音色」，必须整键省略")
        assertTrue(body.contains("\"format\":\"wav\""), "格式不能省——容器由调用方决定")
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
