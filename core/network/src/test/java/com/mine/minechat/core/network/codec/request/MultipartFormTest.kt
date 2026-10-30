package com.mine.minechat.core.network.codec.request

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * multipart 请求体构造单测（[MultipartForm]）。
 *
 * 这是 `codec/request` 的第一个真实消费方（ASR 音频上传）。测的重点不是「能拼出字符串」，
 * 而是几条**会让服务端 400 或静默出错**的约束。
 */
class MultipartFormTest {

    /** 把请求体序列化成文本，便于断言分片内容（测试专用）。 */
    private fun bodyText(parts: List<MultipartForm.Part>): String {
        val buffer = Buffer()
        MultipartForm.build(parts).writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `文本与文件分片都进入请求体`() {
        val text = bodyText(
            listOf(
                MultipartForm.text("model", "whisper-1"),
                MultipartForm.file("file", byteArrayOf(1, 2, 3), "audio.wav"),
            ),
        )
        assertTrue(text.contains("whisper-1"))
        assertTrue(text.contains("filename=\"audio.wav\""))
        assertTrue(text.contains("name=\"file\""))
    }

    @Test
    fun `空值文本分片被跳过`() {
        // 可选字段「存在但为空」在不同兼容层处理不一（有的 400 有的忽略），不放最稳
        val text = bodyText(
            listOf(
                MultipartForm.text("model", "whisper-1"),
                MultipartForm.text("language", ""),
                MultipartForm.text("prompt", ""),
            ),
        )
        assertFalse(text.contains("name=\"language\"")) { "空值分片不该进入请求体" }
        assertFalse(text.contains("name=\"prompt\""))
        assertTrue(text.contains("whisper-1"))
    }

    @Test
    fun `按扩展名推断 MIME`() {
        assertEquals("audio/wav", MultipartForm.mediaTypeFor("a.wav"))
        assertEquals("audio/mpeg", MultipartForm.mediaTypeFor("a.mp3"))
        assertEquals("audio/mp4", MultipartForm.mediaTypeFor("a.m4a"))
        assertEquals("audio/webm", MultipartForm.mediaTypeFor("a.webm"))
        assertEquals("audio/flac", MultipartForm.mediaTypeFor("a.flac"))
    }

    @Test
    fun `扩展名大小写不敏感`() {
        assertEquals("audio/wav", MultipartForm.mediaTypeFor("A.WAV"))
        assertEquals("audio/mpeg", MultipartForm.mediaTypeFor("A.Mp3"))
    }

    @Test
    fun `未知扩展名回落 octet-stream`() {
        // 不瞎猜具体 MIME：多数服务端仍会按文件名判格式，猜错反而按错误解码器解
        assertEquals("application/octet-stream", MultipartForm.mediaTypeFor("a.xyz"))
        assertEquals("application/octet-stream", MultipartForm.mediaTypeFor("noext"))
    }

    @Test
    fun `显式 contentType 优先于扩展名推断`() {
        val text = bodyText(
            listOf(
                MultipartForm.file("file", byteArrayOf(1), "audio.wav", contentType = "audio/ogg"),
            ),
        )
        assertTrue(text.contains("audio/ogg"))
        assertFalse(text.contains("audio/wav")) { "显式 MIME 应覆盖推断值" }
    }

    @Test
    fun `分片相等性按内容比较而非引用`() {
        // 含 ByteArray 的 data class 若不手写 equals，单测里「同样内容应相等」会假红
        val a = MultipartForm.file("file", byteArrayOf(1, 2, 3), "a.wav")
        val b = MultipartForm.file("file", byteArrayOf(1, 2, 3), "a.wav")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())

        val c = MultipartForm.file("file", byteArrayOf(9), "a.wav")
        assertFalse(a == c)
    }

    @Test
    fun `JSON 扁平字段展平为文本分片`() {
        val parts = MultipartForm.fromJsonFields(
            buildJsonObject {
                put("model", "whisper-1")
                put("language", "zh")
                put("empty", "")
            },
        )
        assertEquals(2, parts.size) { "空值字段应被过滤" }
        assertEquals(listOf("model", "language"), parts.map { it.name })
    }

    @Test
    fun `请求体带上 multipart 边界头`() {
        val body = MultipartForm.build(listOf(MultipartForm.text("a", "b")))
        assertEquals("multipart/form-data", body.contentType()?.type + "/" + body.contentType()?.subtype)
        assertTrue(body.contentType()?.parameter("boundary")?.isNotEmpty() == true) {
            "缺 boundary 时服务端无法解析分段"
        }
    }

    @Test
    fun `二进制内容原样透传`() {
        // 音频是二进制，任何字符集转换都会毁掉内容
        val bytes = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte(), 0x0A)
        val buffer = Buffer()
        MultipartForm.build(listOf(MultipartForm.file("file", bytes, "a.wav"))).writeTo(buffer)
        val raw = buffer.readByteArray()
        assertTrue(raw.toList().windowed(bytes.size).any { it == bytes.toList() }) {
            "二进制字节未原样出现在请求体中（可能被当文本转码）"
        }
    }
}
