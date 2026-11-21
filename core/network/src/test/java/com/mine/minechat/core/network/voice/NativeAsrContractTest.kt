package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.debug.PrivateRequestBody
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NativeAsrContractTest {
    private val protocols = listOf(VoiceProtocol.DeepSeek, VoiceProtocol.Qwen, VoiceProtocol.StepFun, VoiceProtocol.Doubao)

    private fun provider(protocol: VoiceProtocol) = Provider(
        id = "test",
        name = protocol.label,
        type = ProviderType.OpenAI,
        baseUrl = protocol.defaultBaseUrl(VoiceKind.ASR).replace("{WorkspaceId}", "ws-abc"),
        path = protocol.defaultPath(VoiceKind.ASR),
        apiKey = "test-key",
    )

    @Test
    fun `四家识别端点各自使用官方鉴权与录音载体`() {
        for (protocol in protocols) {
            val request = buildAsrRequest(provider(protocol), protocol, protocol.defaultAsrModel, wave(), "x.wav", "zh", "prompt")
            assertNotNull(request.tag(PrivateRequestBody::class.java))
            val body = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
            when (protocol) {
                VoiceProtocol.DeepSeek -> {
                    assertEquals("https://api.deepseek.com/v1/tools/asr", request.url.toString())
                    assertTrue("name=\"file\"; filename=\"x.wav\"" in body)
                    assertFalse("name=\"model\"" in body || "name=\"language\"" in body || "name=\"prompt\"" in body)
                }
                VoiceProtocol.Qwen -> {
                    assertEquals("https://ws-abc.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/chat/completions", request.url.toString())
                    assertTrue("\"model\":\"qwen3-asr-flash\"" in body && "data:audio/wav;base64," in body)
                    assertTrue("\"stream\":false" in body)
                }
                VoiceProtocol.StepFun -> {
                    assertEquals("https://api.stepfun.com/v1/audio/asr/sse", request.url.toString())
                    assertEquals("text/event-stream", request.header("Accept"))
                    assertTrue("\"transcription\":{\"language\":\"zh\",\"model\":\"stepaudio-3-asr-max\"}" in body)
                    assertTrue("\"format\":{\"type\":\"wav\"}" in body)
                    assertFalse("data:audio/" in body)
                }
                VoiceProtocol.Doubao -> {
                    assertEquals("https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash", request.url.toString())
                    assertEquals("test-key", request.header("X-Api-Key"))
                    assertEquals("volc.bigasr.auc_turbo", request.header("X-Api-Resource-Id"))
                    assertEquals("-1", request.header("X-Api-Sequence"))
                    assertTrue("\"audio\":{\"data\":" in body && "\"model_name\":\"bigmodel\"" in body)
                    assertFalse("test-key" in body)
                }
                else -> error("unexpected protocol")
            }
            if (protocol != VoiceProtocol.Doubao) assertEquals("Bearer test-key", request.header("Authorization"))
        }
    }

    @Test
    fun `DeepSeek 在请求前拒绝超时长和超体积录音`() {
        assertNotNull(DeepSeekAsrFile.body("", wave(120), "x.wav", "", ""))
        val tooLong = assertThrows(IllegalArgumentException::class.java) {
            DeepSeekAsrFile.body("", wave(121), "x.wav", "", "")
        }
        assertTrue("120 秒" in tooLong.message.orEmpty())
        val tooLarge = assertThrows(IllegalArgumentException::class.java) {
            DeepSeekAsrFile.body("", ByteArray(8 * 1024 * 1024 + 1), "x.ogg", "", "")
        }
        assertTrue("8 MiB" in tooLarge.message.orEmpty())
    }

    @Test
    fun `四家完整响应经仓库返回同一纯文本`() = runBlocking {
        val responses = listOf(
            """{"text":" 你好 "}""",
            """{"choices":[{"message":{"content":[{"type":"text","text":" 你好 "}]}}]}""",
            "data: {\"type\":\"transcript.text.delta\",\"delta\":\"半句\"}\n\ndata: {\"type\":\"transcript.text.done\",\"text\":\" 你好 \"}\n\n",
            """{"result":{"text":" 你好 "}}""",
        )
        for ((protocol, body) in protocols.zip(responses)) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").header("X-Api-Status-Code", "20000000")
                    .body(body.toResponseBody()).build()
            }.build()
            val asr = AsrRepositoryImpl(client, client)
            assertEquals("你好", asr.transcribe(provider(protocol), protocol.defaultAsrModel, wave(), "x.wav", "zh", "", protocol))
        }
    }

    @Test
    fun `阶跃断流及豆包业务失败拒绝回填`() {
        assertThrows(IllegalStateException::class.java) {
            readStepFunAsr(sequenceOf("""data: {"type":"transcript.text.delta","delta":"半句"}""", "data: [DONE]"))
        }
        val error = assertThrows(IllegalStateException::class.java) {
            readStepFunAsr(sequenceOf("""data: {"type":"error","message":"quota"}"""))
        }
        assertTrue("quota" in error.message.orEmpty())

        val doubao = provider(VoiceProtocol.Doubao)
        fun response(code: String) = Response.Builder()
            .request(buildAsrRequest(doubao, VoiceProtocol.Doubao, "volc.bigasr.auc_turbo", wave(), "x.wav", "", ""))
            .protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("X-Api-Status-Code", code).body("{}".toResponseBody()).build()
        response("20000003").use { assertEquals("", readDoubaoAsr(it)) }
        response("45000001").use { assertThrows(IllegalStateException::class.java) { readDoubaoAsr(it) } }
    }

    private fun wave(seconds: Int = 1): ByteArray {
        val pcmSize = 32_000 * seconds
        return ByteBuffer.allocate(44 + pcmSize).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + pcmSize).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcmSize).array()
    }
}
