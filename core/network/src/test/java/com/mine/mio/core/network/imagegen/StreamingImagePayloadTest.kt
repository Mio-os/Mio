package com.mine.mio.core.network.imagegen

import com.mine.mio.core.domain.attachment.ImageBytes
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StreamingImagePayloadTest {
    private val pngSignature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    @Test
    fun decodesLargeBase64WithoutMaterializingJsonString() = runBlocking {
        val original = ByteArray(99_998) { (it * 17).toByte() }.also {
            System.arraycopy(pngSignature, 0, it, 0, pngSignature.size)
        }
        val base64 = Base64.getEncoder().encodeToString(original)
        val json = """{"data":[{"url":"https://example.test/image","b64_json":"$base64"}]}"""
        val decoded = consumeGeneratedImage(json.byteInputStream(), { error("URL must not be used") }) { image ->
            ByteArrayOutputStream().apply { image.writeTo(this) }.toByteArray()
        }
        assertArrayEquals(original, decoded)
    }

    @Test
    fun acceptsFallbackUrlAndRejectsBrokenTail() {
        runBlocking {
            val json = """{"images":[{"url":"https://example.test/image"}]}"""
            val result = consumeGeneratedImage(json.byteInputStream(), { url ->
                assertEquals("https://example.test/image", url)
                ImageBytes { it.write(42) }
            }) { media -> ByteArrayOutputStream().apply { media.writeTo(this) }.toByteArray() }
            assertArrayEquals(byteArrayOf(42), result)
        }
        assertThrows(Exception::class.java) {
            runBlocking {
                val broken = """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(pngSignature)}"}]"""
                consumeGeneratedImage(broken.byteInputStream(), { error("unexpected URL") }) { media ->
                    media.writeTo(ByteArrayOutputStream())
                }
            }
        }
    }

    @Test
    fun streamingValidatorAcceptsValidHeadersAndRejectsCorruptPayloadsWithoutWritingBytes() {
        val validBmp = ByteArray(58).apply {
            this[0] = 'B'.code.toByte()
            this[1] = 'M'.code.toByte()
            this[2] = 58
            this[10] = 54
            this[14] = 40
        }
        assertEquals("image/png", sniffValidGeneratedImageMime(pngSignature))
        assertEquals("image/jpeg", sniffValidGeneratedImageMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/gif", sniffValidGeneratedImageMime("GIF89a\u0001\u0000".toByteArray(Charsets.US_ASCII)))
        assertEquals("image/webp", sniffValidGeneratedImageMime("RIFF\u0018\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.US_ASCII)))
        assertEquals("image/bmp", sniffValidGeneratedImageMime(validBmp))
        assertEquals("image/avif", sniffValidGeneratedImageMime(byteArrayOf(0, 0, 0, 0x1C) + "ftypavif".toByteArray(Charsets.US_ASCII)))
        assertEquals("image/heic", sniffValidGeneratedImageMime(byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray(Charsets.US_ASCII)))

        for (bad in listOf(
            ByteArray(0),
            "NOT_A_REAL_PNG_CORRUPT_BYTES".toByteArray(),
            "<html><body>502 Bad Gateway</body></html>".toByteArray(),
            "BM_PLAIN_TEXT_NOT_A_REAL_BMP_IMAGE_FILE_123456".toByteArray(),
        )) {
            assertNull(sniffValidGeneratedImageMime(bad))
            val sink = ByteArrayOutputStream()
            val out = ValidatingImageOutputStream(limitedImageOutput(sink))
            val ex = assertThrows(IllegalStateException::class.java) {
                out.write(bad)
                out.finish()
            }
            assertTrue(ex.message.orEmpty().contains(CorruptImageErrorMessage))
            assertEquals(0, sink.size(), "corrupt payload must never write garbage bytes downstream")
        }

        // 流式 JSON b64_json 损坏响应亦必须拒收
        val corruptB64 = Base64.getEncoder().encodeToString("NOT_A_REAL_PNG_CORRUPT_BYTES".toByteArray())
        val corruptJson = """{"data":[{"b64_json":"$corruptB64"}]}"""
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                consumeGeneratedImage(corruptJson.byteInputStream(), { error("unexpected URL") }) { image ->
                    ByteArrayOutputStream().also { image.writeTo(it) }
                }
            }
        }
        assertTrue(ex.message.orEmpty().contains(CorruptImageErrorMessage))
    }
}
