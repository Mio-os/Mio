package com.mine.minechat.core.network.imagegen.advanced

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64

class GeminiImagePayloadTest {
    @TempDir lateinit var cache: File
    private val bytes = Base64.getDecoder().decode(samplePng) + ByteArray(9216) { it.toByte() }
    private val data = Base64.getEncoder().encodeToString(bytes)
    private fun response(parts: String) = """{"candidates":[{"content":{"parts":[$parts]}}]}"""
    private fun parse(payload: String) = runBlocking {
        consumeGeminiImage(payload.byteInputStream(), cache) { image -> ByteArrayOutputStream().also { image.writeTo(it) }.toByteArray() }
    }

    @TestFactory fun orderedAndUnorderedParts() = listOf("image/png", "image/jpeg", "image/webp").flatMap { mime ->
        listOf(""""mimeType":"$mime","data":"$data"""", """"data":"$data","mimeType":"$mime"""").flatMap { fields ->
            listOf("", """{"text":"description"},""", """{"inlineData":{"data":"QQ==","mimeType":"image/png"},"thought":true},""").mapIndexed { index, prefix ->
                DynamicTest.dynamicTest("$mime order=${fields.startsWith("\"mimeType")} prefix=$index") {
                    assertArrayEquals(bytes, parse(response(prefix + """{"inlineData":{$fields}}""")))
                    assertTrue(cache.list().orEmpty().isEmpty())
                }
            }
        }
    }
    @TestFactory fun invalidParts() = listOf("{}", "{", response("""{"inlineData":{"data":"QQ==","mimeType":"image/png"}}""").dropLast(1), response(""), response("""{"text":"only"}"""),
        response("""{"inlineData":{"data":"QQ==","mimeType":"audio/wav"}}"""),
        response("""{"inlineData":{"data":"QQ==","mimeType":"image/png"},"thought":true}"""),
        response("""{"inlineData":{"data":"%","mimeType":"image/png"}}"""),
        response("""{"inlineData":{"data":"","mimeType":"image/png"}}"""),
        response("""{"nested":{"inlineData":{"data":"QQ==","mimeType":"image/png"}}}""")).mapIndexed { index, payload ->
            DynamicTest.dynamicTest("invalid $index") {
                assertThrows(Exception::class.java) { parse(payload) }; assertTrue(cache.list().orEmpty().isEmpty())
            }
        }
    @Test fun requestIsNativeAndEscapesPrompt() {
        val prompt = "换行\n\"引号\"与猫"
        val request = geminiImageBody(prompt, "16:9")
        assertEquals(setOf("contents", "generationConfig"), request.keys)
        assertTrue(request.toString().contains("16:9")); assertTrue(request.toString().contains("\\n"))
    }
}
