package com.mine.mio.core.network.imagegen

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

// 生图响应解析 + 请求体契约单测：双形双载体（OpenAI data[] / SiliconFlow images[]），缺字段抛可读异常
class ImageGenParseTest {

    private fun varargObject(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject {
        pairs.forEach { (k, v) -> put(k, v) }
    }

    private val validPng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
    )

    @Test
    fun `data b64 载体解码为字节`() {
        val encoded = Base64.getEncoder().encodeToString(validPng)
        val response = buildJsonObject {
            put("created", 123L)
            put("data", buildJsonArray { add(varargObject("b64_json" to encoded)) })
        }
        val payload = assertInstanceOf(ImagePayload.B64::class.java, parseImagePayload(response))
        assertTrue(payload.decoded.contentEquals(validPng))
    }

    @Test
    fun `data url 载体收 url`() {
        val response = buildJsonObject {
            put("data", buildJsonArray { add(varargObject("url" to "https://cdn/x.png")) })
        }
        val payload = assertInstanceOf(ImagePayload.Url::class.java, parseImagePayload(response))
        assertEquals("https://cdn/x.png", payload.url)
    }

    @Test
    fun `同项 b64 与 url 并存时 b64 优先`() {
        val encoded = Base64.getEncoder().encodeToString(validPng)
        val response = buildJsonObject {
            put("data", buildJsonArray { add(varargObject("b64_json" to encoded, "url" to "https://cdn/x.png")) })
        }
        assertInstanceOf(ImagePayload.B64::class.java, parseImagePayload(response))
    }

    @Test
    fun `data 多张防御性收首张`() {
        val response = buildJsonObject {
            put(
                "data",
                buildJsonArray {
                    add(varargObject("url" to "https://cdn/first.png"))
                    add(varargObject("url" to "https://cdn/second.png"))
                },
            )
        }
        val payload = assertInstanceOf(ImagePayload.Url::class.java, parseImagePayload(response))
        assertEquals("https://cdn/first.png", payload.url)
    }

    @Test
    fun `images url 形（SiliconFlow）收首张`() {
        val response = buildJsonObject {
            put(
                "images",
                buildJsonArray {
                    add(varargObject("url" to "https://sf/a.webp"))
                    add(varargObject("url" to "https://sf/b.webp"))
                },
            )
        }
        val payload = assertInstanceOf(ImagePayload.Url::class.java, parseImagePayload(response))
        assertEquals("https://sf/a.webp", payload.url)
    }

    @Test
    fun `data 空 url 跳过落到 images 形`() {
        // 防御：data[0].url 空串不算载体，继续往后找（两家响应变形的兜底）
        val response = buildJsonObject {
            put("data", buildJsonArray { add(varargObject("url" to "")) })
            put("images", buildJsonArray { add(varargObject("url" to "https://sf/a.webp")) })
        }
        val payload = assertInstanceOf(ImagePayload.Url::class.java, parseImagePayload(response))
        assertEquals("https://sf/a.webp", payload.url)
    }

    @Test
    fun `缺图片字段抛可读异常`() {
        val response = varargObject("created" to "123")
        val e = runCatching { parseImagePayload(response) }.exceptionOrNull()
        assertTrue(e?.message?.contains("生图响应缺图片字段") == true, "错误文本应可读，实际：${e?.message}")
    }

    @Test
    fun `非法 b64 抛可读异常`() {
        val response = buildJsonObject {
            put("data", buildJsonArray { add(varargObject("b64_json" to "!!!not-base64!!!")) })
        }
        val e = runCatching { parseImagePayload(response) }.exceptionOrNull()
        assertTrue(e?.message?.contains("b64_json 解码失败") == true, "错误文本应可读，实际：${e?.message}")
    }

    @Test
    fun `损坏或非图片魔数 b64 必须拒收并抛可读异常`() {
        for (corrupt in listOf(
            "NOT_A_REAL_PNG_CORRUPT_BYTES".toByteArray(),
            "<html>502 Bad Gateway</html>".toByteArray(),
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), // 截断 4 字节 PNG 头
        )) {
            val encoded = Base64.getEncoder().encodeToString(corrupt)
            val response = buildJsonObject {
                put("data", buildJsonArray { add(varargObject("b64_json" to encoded)) })
            }
            val e = runCatching { parseImagePayload(response) }.exceptionOrNull()
            assertTrue(
                e?.message?.contains(CorruptImageErrorMessage) == true,
                "损坏字节必须报错拒收，实际：${e?.message}",
            )
        }
    }

    @Test
    fun `请求体恒两键 model 与 prompt`() {
        val body = buildImageGenBody("Kwai-Kolors/Kolors", "黄昏湖面上的一叶小舟")
        assertEquals(setOf("model", "prompt"), body.keys, "D3 最小请求契约：恒两键，多余键不发")
        assertEquals("Kwai-Kolors/Kolors", body["model"]?.toString()?.trim('"'))
        assertEquals("黄昏湖面上的一叶小舟", body["prompt"]?.toString()?.trim('"'))
    }
}
