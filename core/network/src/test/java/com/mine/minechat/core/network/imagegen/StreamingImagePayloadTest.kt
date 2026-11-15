package com.mine.minechat.core.network.imagegen

import com.mine.minechat.core.domain.attachment.ImageBytes
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class StreamingImagePayloadTest {
    @Test
    fun decodesLargeBase64WithoutMaterializingJsonString() = runBlocking {
        val original = ByteArray(99_998) { (it * 17).toByte() }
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
                val broken = """{"data":[{"b64_json":"Zg=="}]"""
                consumeGeneratedImage(broken.byteInputStream(), { error("unexpected URL") }) { media ->
                    media.writeTo(ByteArrayOutputStream())
                }
            }
        }
    }
}
