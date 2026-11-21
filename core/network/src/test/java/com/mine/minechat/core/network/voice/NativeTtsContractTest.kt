package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.model.VoiceProtocol.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class NativeTtsContractTest {
    private fun profile(protocol: VoiceProtocol) = Provider(
        id = "p", name = protocol.label, type = ProviderType.OpenAI,
        baseUrl = protocol.defaultTtsBaseUrl, path = protocol.defaultTtsPath, apiKey = "secret",
    )

    private fun post(protocol: VoiceProtocol, voice: String = "test") =
        ttsPost(profile(protocol), protocol, protocol.defaultModel, voice, "你好", protocol.defaultTtsFormat, "")

    @Test
    fun `各厂商固定报文不混用字段与鉴权`() {
        val contracts = listOf(
            Triple(DeepSeek, "https://api.deepseek.com/v1/tools/tts",
                """{"text":"你好","voice_id":"test","format":"wav","filter_markdown":true}"""),
            Triple(MiniMax, "https://api.minimax.cn/v1/t2a_v2",
                """{"text":"你好","model":"speech-2.8-hd","stream":false,"output_format":"hex","voice_setting":{"voice_id":"test"},"audio_setting":{"format":"mp3"}}"""),
            Triple(Qwen, "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
                """{"model":"qwen3-tts-flash","input":{"text":"你好","voice":"test"}}"""),
            Triple(Grok, "https://api.x.ai/v1/tts",
                """{"text":"你好","voice_id":"test","language":"auto","output_format":{"codec":"mp3"}}"""),
            Triple(ElevenLabs, "https://api.elevenlabs.io/v1/text-to-speech/test?output_format=mp3_44100_128",
                """{"text":"你好","model_id":"eleven_multilingual_v2"}"""),
            Triple(StepFun, "https://api.stepfun.com/v1/audio/speech",
                """{"model":"stepaudio-3-tts","input":"你好","voice":"test","response_format":"wav","language":"zh"}"""),
            Triple(FishAudio, "https://api.fish.audio/v1/tts",
                """{"text":"你好","reference_id":"test","format":"mp3"}"""),
            Triple(Doubao, "https://openspeech.bytedance.com/api/v3/tts/unidirectional",
                """{"req_params":{"text":"你好","speaker":"test","audio_params":{"format":"mp3"}}}"""),
        )
        for ((protocol, url, json) in contracts) {
            val request = post(protocol)
            val body = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
            assertEquals(url, request.url.toString())
            assertEquals("POST", request.method)
            assertEquals(json, body)
            when (protocol) {
                ElevenLabs -> {
                    assertEquals("secret", request.header("xi-api-key"))
                    assertNull(request.header("Authorization"))
                }
                Doubao -> {
                    assertEquals("secret", request.header("X-Api-Key"))
                    assertEquals("seed-tts-2.0", request.header("X-Api-Resource-Id"))
                    assertFalse(request.header("X-Api-Request-Id").isNullOrBlank())
                    assertNull(request.header("Authorization"))
                }
                else -> assertEquals("Bearer secret", request.header("Authorization"))
            }
        }
        assertEquals("s2.1-pro-free", post(FishAudio).header("model"))
        assertEquals("/v1/text-to-speech/a%2Fb%3F%23", post(ElevenLabs, "a/b?#").url.encodedPath)
    }

    @Test
    fun `DeepSeek 分段限制按最坏计费字符校验且不掺模型字段`() {
        fun request(text: String) = ttsPost(profile(DeepSeek), DeepSeek, "", "tide", text, "wav", "")
        assertTrue(request("字".repeat(5000)).body!!.contentLength() < 64 * 1024)
        assertThrows(IllegalArgumentException::class.java) { request("字".repeat(5001)) }
    }

    @Test
    fun `DeepSeek WAV 校验截断并为未知长度流补头`() {
        val expected = wave()
        assertArrayEquals(expected, checkTtsWav(expected.clone(), "DeepSeek", streamed = true))
        assertArrayEquals(expected, checkTtsWav(wave(-1), "DeepSeek", streamed = true))
        assertThrows(IllegalStateException::class.java) {
            checkTtsWav(expected.copyOf(expected.size - 2), "DeepSeek", streamed = true)
        }
        assertThrows(IllegalStateException::class.java) {
            checkTtsWav(wave(-1).copyOf(expected.size - 1), "DeepSeek", streamed = true)
        }
    }

    @Test
    fun `MiniMax 必须先检查业务码再解码`() {
        assertArrayEquals(byteArrayOf(0, -1), parseMiniMaxAudio(
            """{"base_resp":{"status_code":0},"data":{"audio":"00ff"}}""",
        ))
        val e = assertThrows(IllegalStateException::class.java) {
            parseMiniMaxAudio("""{"base_resp":{"status_code":1004,"status_msg":"login fail"},"data":{"audio":"00"}}""")
        }
        assertTrue("1004" in e.message.orEmpty())
    }

    @Test
    fun `豆包成功前不交音频，HTTP 传输分片与 JSON 对象边界无关`() {
        val frames = """{"code":0,"data":"AQI="}{"code":0,"data":null}
            {"code":0,"data":"AwQ="}{"code":20000000,"data":null}"""
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), readDoubaoAudio(frames.byteInputStream()))
        assertThrows(IllegalStateException::class.java) {
            readDoubaoAudio(frames.substringBeforeLast("""{"code":20000000""").byteInputStream())
        }
        assertThrows(IllegalStateException::class.java) {
            readDoubaoAudio("""{"code":0,"data":"AQI="}{"code":45000000,"message":"denied"}""".byteInputStream())
        }
    }

    @Test
    fun `Qwen 下载保留预签名查询但没有合成凭据`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request().also(requests::add)
            val body = if (request.method == "POST") {
                """{"output":{"audio":{"url":"http://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/t.wav?Signature=A%2Bb"}}}"""
                    .toResponseBody("application/json".toMediaType())
            } else wave().toResponseBody("audio/wav".toMediaType())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build()
        }.build()
        val audio = TtsRepositoryImpl(client, client).synthesize(profile(Qwen), "qwen3-tts-flash", "Cherry", "你好", "wav", Qwen)
        assertArrayEquals(wave(), audio)
        assertEquals(listOf("POST", "GET"), requests.map { it.method })
        assertEquals("Bearer secret", requests[0].header("Authorization"))
        assertEquals("https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/t.wav?Signature=A%2Bb", requests[1].url.toString())
        assertNull(requests[1].header("Authorization"))
        assertThrows(IllegalStateException::class.java) {
            qwenAudioRequest("""{"output":{"audio":{"url":"http://example.com/t.wav"}}}""")
        }
        Unit
    }

    @Test
    fun `停止 DeepSeek 合成会关闭仍在接收音频的连接`() = runBlocking {
        ServerSocket(0).use { server ->
            val closed = CountDownLatch(1)
            val started = CountDownLatch(1)
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: 48\r\n\r\nRIFF".toByteArray())
                    out.flush()
                    val input = socket.getInputStream()
                    while (input.read() != -1) Unit
                    closed.countDown()
                }
            }
            val client = OkHttpClient.Builder().eventListener(object : EventListener() {
                override fun responseBodyStart(call: Call) { started.countDown() }
            }).build()
            val target = profile(DeepSeek).copy(baseUrl = "http://127.0.0.1:${server.localPort}")
            val job = launch {
                TtsRepositoryImpl(client, client).synthesize(target, "", "stella", "你好", "wav", DeepSeek)
            }
            assertTrue(withContext(Dispatchers.IO) { started.await(3, TimeUnit.SECONDS) })
            job.cancelAndJoin()
            assertTrue(withContext(Dispatchers.IO) { closed.await(3, TimeUnit.SECONDS) })
        }
    }

    private fun wave(sentinel: Int? = null): ByteArray = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(sentinel ?: 40).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(sentinel ?: 4).putInt(1234).array()
}
