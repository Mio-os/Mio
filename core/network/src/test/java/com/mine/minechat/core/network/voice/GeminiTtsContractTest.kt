package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.*
import kotlinx.serialization.json.*
import okio.Buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GeminiTtsContractTest {
    private fun chunk(encoded: String) = """data: {"event_type":"step.delta","delta":{"type":"audio","data":"$encoded"}}"""
    private val done = """data: {"event_type":"interaction.completed","interaction":{"status":"completed"}}"""

    @Test fun streamsBeforeCompletionAndAlignsSplitSamples() {
        val heard = mutableListOf<Byte>()
        val lines = sequence {
            yield(chunk("AQID")); yield("")
            assertEquals(listOf<Byte>(1, 2), heard)
            yield(chunk("BA==")); yield("")
            yield(done); yield("")
        }
        readGeminiPcm(lines) { heard.addAll(it.toList()) }
        assertEquals(listOf<Byte>(1, 2, 3, 4), heard)
    }

    @Test fun rejectsTruncatedFailedAndEmptyCompletions() {
        listOf(listOf(chunk("AQI="), ""), listOf(chunk("AQ=="), "", done, ""), listOf(done, ""),
            listOf("""data: {"event_type":"error"}""", "")).forEach {
            assertThrows(IllegalStateException::class.java) { readGeminiPcm(it.asSequence()) { true } }
        }
    }

    private val protocol = VoiceProtocol.Gemini
    private val target = Provider(id = "p", name = "p", type = ProviderType.OpenAI,
        baseUrl = protocol.defaultTtsBaseUrl, path = protocol.defaultTtsPath, apiKey = "fixture")

    @Test fun networkDeliversFirstAudioBeforeEndAndAllowsStoppingEarly() = runBlocking {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext(protocol.defaultTtsPath) { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                it.responseHeaders.set("Content-Type", "text/event-stream")
                it.sendResponseHeaders(200, 0)
                it.responseBody.write((chunk("AQI=") + "\n\n").toByteArray())
                it.responseBody.flush()
                release.await(5, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val client = OkHttpClient()
            val provider = target.copy(baseUrl = "http://127.0.0.1:" + server.address.port)
            val result = withTimeout(3000) {
                TtsRepositoryImpl(client, client).streamPcm(provider, protocol.defaultModel, "Kore", "读", protocol, "").first()
            }
            assertArrayEquals(byteArrayOf(1, 2), result)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test fun httpErrorsDoNotRetryOrEchoPrivateResponse() {
        for (status in listOf(401, 429)) {
            var calls = 0
            val privateClient = OkHttpClient.Builder().addInterceptor {
                calls++
                Response.Builder().request(it.request()).code(status).message("error")
                    .protocol(Protocol.HTTP_1_1).body("private payload".toResponseBody()).build()
            }.build()
            val blocked = OkHttpClient.Builder().addInterceptor { error("使用了抓包客户端") }.build()
            val result = assertThrows(IllegalStateException::class.java) {
                runBlocking { TtsRepositoryImpl(blocked, privateClient)
                    .streamPcm(target, protocol.defaultModel, "Kore", "读", protocol, "").toList() }
            }
            assertFalse("private" in result.message.orEmpty())
            assertEquals(1, calls)
        }
    }

    @Test fun batchExtractsOnlyModelAudioAndValidatesWaveContainer() {
        val wav = java.nio.ByteBuffer.allocate(48).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(40).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(4).putInt(0).array()
        fun response(data: String) = """{"steps":[{"type":"user_input","content":[]},
            {"type":"model_output","content":[{"type":"audio","data":"$data"}]}]}"""
        assertArrayEquals(wav, readGeminiWav(response(java.util.Base64.getEncoder().encodeToString(wav))))
        assertThrows(IllegalStateException::class.java) { readGeminiWav(response("AA==")) }
    }

    @Test fun ignoresNonAudioEventsAndHonorsConsumerStop() {
        val lines = sequenceOf("event: step.delta", """data: {"event_type":"step.delta",""",
            """data: "delta":{"type":"text","text":"x"}}""", "", chunk("AQI="), "")
        var count = 0
        readGeminiPcm(lines) { count++; false }
        assertEquals(1, count)
    }

    @Test fun requestUsesGoogleHeaderAndSeparatesTextStyleAndVoice() {
        val protocol = VoiceProtocol.Gemini
        val provider = Provider(id = "p", name = "p", type = ProviderType.OpenAI,
            baseUrl = protocol.defaultTtsBaseUrl, path = protocol.defaultTtsPath, apiKey = "fixture")
        val request = ttsPost(provider, protocol, protocol.defaultModel, "voice_x", "原文", "wav", "轻声", true)
        assertNull(request.header("Authorization"))
        assertEquals("fixture", request.header("x-goog-api-key"))
        assertTrue(request.body!!.isOneShot())
        val json = Json.parseToJsonElement(Buffer().apply { request.body!!.writeTo(this) }.readUtf8()).jsonObject
        val content = json["input"]!!.jsonArray.single().jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("原文", content["text"]!!.jsonPrimitive.content)
        assertEquals("轻声", content["annotations"]!!.jsonArray.single().jsonObject["style"]!!.jsonPrimitive.content)
        assertEquals("voice_x", json["generation_config"]!!.jsonObject["speech_config"]!!.jsonArray.single().jsonObject["voice"]!!.jsonPrimitive.content)
        assertTrue(json["stream"]!!.jsonPrimitive.boolean)
    }
}
