package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProtocol
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MiMoPcmStreamTest {
    @Test
    fun `首块在服务器发结束帧前交给调用方`() = runBlocking {
        val allowFinish = CountDownLatch(1)
        val firstDelivered = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var body = ""
        var accept: String? = null
        server.createContext("/chat/completions") { exchange ->
            exchange.use {
                body = exchange.requestBody.bufferedReader().readText()
                accept = exchange.requestHeaders.getFirst("Accept")
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { out ->
                    out.write((frame("AQI=") + "\n\n").toByteArray())
                    out.flush()
                    if (allowFinish.await(3, TimeUnit.SECONDS)) {
                        firstDelivered.countDown()
                        out.write((frame("AwQ=") + "\n\ndata: {\"choices\":[{\"finish_reason\":\"stop\"}]}\n\n").toByteArray())
                    }
                }
            }
        }
        server.start()
        try {
            val client = OkHttpClient()
            val provider = Provider(
                id = "mimo", name = "MiMo", type = ProviderType.OpenAI,
                baseUrl = "http://127.0.0.1:${server.address.port}", path = "/chat/completions",
            )
            val chunks = withTimeout(5_000) {
                TtsRepositoryImpl(client, client)
                    .streamPcm(provider, "mimo-v2.5-tts", "Chloe", "你好", VoiceProtocol.MiMo, "平静")
                    .onEach { allowFinish.countDown() }.toList()
            }
            assertEquals(0L, firstDelivered.count)
            assertEquals(listOf(listOf<Byte>(1, 2), listOf<Byte>(3, 4)), chunks.map(ByteArray::toList))
            assertEquals("text/event-stream", accept)
            assertTrue("\"stream\":true" in body && "\"format\":\"pcm16\"" in body)
            assertTrue("\"role\":\"assistant\",\"content\":\"你好\"" in body)
            assertTrue("\"role\":\"user\",\"content\":\"平静\"" in body)
        } finally {
            allowFinish.countDown()
            server.stop(0)
        }
    }

    @Test
    fun `音频收到一半断流与服务端终止都报错`() {
        assertThrows(IllegalStateException::class.java) { readMiMoPcm(sequenceOf(frame("AQI="))) { true } }
        assertThrows(IllegalStateException::class.java) {
            readMiMoPcm(sequenceOf(frame("AQI="), """data: {"choices":[{"finish_reason":"content_filter"}]}""")) { true }
        }
        assertThrows(IllegalStateException::class.java) { readMiMoPcm(sequenceOf(frame("AQ=="), "data: [DONE]")) { true } }
    }

    private fun frame(data: String): String = """data: {"choices":[{"delta":{"audio":{"data":"$data"}},"finish_reason":null}]}"""
}
