package com.mine.mio.core.network.voice

import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.MAX_SSE_LINE_BYTES
import com.mine.mio.core.network.http.bounded
import com.mine.mio.core.network.http.boundedLines
import com.mine.mio.core.network.http.readBytesBounded
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.network.transport.HttpFailure
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Base64

// 各协议接收一段文本，组装完整音频后交给朗读缓存和播放器。
class TtsRepositoryImpl internal constructor(
    private val client: OkHttpClient,
    private val privateClient: OkHttpClient,
) : TtsRepository {
    constructor(http: HttpClients) : this(
        http.derived(readTimeoutSeconds = 60) {
            retryOnConnectionFailure(false)
            followRedirects(false)
        },
        http.derived(readTimeoutSeconds = 60) {
            retryOnConnectionFailure(false)
            followRedirects(false)
            // Gemini 的语音数据、密钥和 Qwen 的预签名下载地址不进入抓包。
            interceptors().clear()
        },
    )

    override suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): ByteArray {
        require(text.isNotBlank()) { "待合成文本为空" }
        require(provider.type == ProviderType.OpenAI) { "语音合成需要专用语音配置" }
        val format = if (protocol.fixedTtsFormat) protocol.defaultTtsFormat else responseFormat
        val request = ttsPost(provider, protocol, modelName, voice, text, format, instruction)
        val audio = if (protocol == VoiceProtocol.Qwen) {
            val download = privateClient.readTts(request, protocol) {
                qwenAudioRequest(it.readUtf8Bounded(MAX_TTS_JSON_BYTES, "Qwen TTS"))
            }
            privateClient.readTts(download, protocol) {
                checkTtsWav(it.readBytesBounded(MAX_TTS_AUDIO_BYTES, protocol.label), protocol.label)
            }
        } else if (protocol == VoiceProtocol.Gemini) {
            privateClient.readTts(request, protocol) {
                readGeminiWav(it.readUtf8Bounded(MAX_TTS_ENCODED_JSON_BYTES, "Gemini TTS"))
            }
        } else {
            client.readTts(request, protocol) { body ->
                when (protocol) {
                    VoiceProtocol.MiMo -> parseMiMoTtsAudio(body.readBytesBounded(MAX_TTS_ENCODED_JSON_BYTES, "MiMo TTS"))
                    VoiceProtocol.DeepSeek -> checkTtsWav(body.readBytesBounded(MAX_TTS_AUDIO_BYTES, protocol.label), protocol.label, streamed = true)
                    VoiceProtocol.MiniMax -> parseMiniMaxAudio(body.readUtf8Bounded(MAX_TTS_ENCODED_JSON_BYTES, "MiniMax TTS"))
                    VoiceProtocol.Doubao -> readDoubaoAudio(body.byteStream().bounded(MAX_TTS_ENCODED_JSON_BYTES, "豆包 TTS"))
                    else -> body.readBytesBounded(MAX_TTS_AUDIO_BYTES, "${protocol.label} TTS")
                }
            }
        }
        check(audio.isNotEmpty()) { "${protocol.label} 返回空音频" }
        return audio
    }

    override fun streamPcm(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): Flow<ByteArray> = callbackFlow {
        require(text.isNotBlank()) { "待合成文本为空" }
        require(protocol.streamingPcm != null && provider.type == ProviderType.OpenAI) {
            "此语音配置不支持流式朗读"
        }
        val request = ttsPost(provider, protocol, modelName, voice, text, "pcm16", instruction, stream = true)
        val call = (if (protocol == VoiceProtocol.Gemini) privateClient else client).newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(ttsIoFailure(protocol, e)) }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        check(it.isSuccessful) { ttsHttpFailure(protocol, it) }
                        val body = checkNotNull(it.body) { "${protocol.label} 返回空响应" }
                        val lines = body.source().boundedLines(MAX_SSE_LINE_BYTES)
                        val emit: (ByteArray) -> Boolean = { chunk -> trySendBlocking(chunk).isSuccess }
                        if (protocol == VoiceProtocol.Gemini) readGeminiPcm(lines, emit) else readMiMoPcm(lines, emit)
                    }
                }
                val failure = result.exceptionOrNull()
                close(if (failure is IOException) ttsIoFailure(protocol, failure) else failure)
            }
        })
        awaitClose { call.cancel() }
    }.buffer(0)

    internal companion object {
        const val MAX_TTS_JSON_BYTES = 2L * 1024 * 1024
        const val MAX_TTS_AUDIO_BYTES = 50L * 1024 * 1024
        const val MAX_TTS_ENCODED_JSON_BYTES = 64L * 1024 * 1024
    }
}

private suspend fun <T> OkHttpClient.readTts(
    request: Request,
    protocol: VoiceProtocol,
    read: (ResponseBody) -> T,
): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    // 在回调里读完并关闭，读取响应体期间取消仍然能关底层连接。
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) =
            continuation.resumeWith(Result.failure(ttsIoFailure(protocol, e)))

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    check(it.isSuccessful) { ttsHttpFailure(protocol, it) }
                    read(checkNotNull(it.body) { "${protocol.label} 返回空响应" })
                }
            }.recoverCatching { e ->
                throw if (e is IOException) ttsIoFailure(protocol, e) else e
            }
            continuation.resumeWith(result)
        }
    })
}

private fun ttsIoFailure(protocol: VoiceProtocol, cause: IOException): IOException {
    val detail = if (cause is SocketTimeoutException) "语音合成请求超时" else "语音连接失败或响应提前断开"
    return IOException("${protocol.label}：$detail", cause)
}

private fun ttsHttpFailure(protocol: VoiceProtocol, response: Response): String {
    val rawBody = if (protocol == VoiceProtocol.Qwen || protocol == VoiceProtocol.Gemini) {
        ""
    } else {
        runCatching { response.peekBody(64L * 1024L).string() }.getOrDefault("")
    }
    if (protocol == VoiceProtocol.Gemini && response.code in listOf(400, 404)) {
        return "Gemini TTS HTTP ${response.code}，请检查模型与音色；云端音色可重新获取后选用"
    }
    val message = if (protocol == VoiceProtocol.DeepSeek) when (response.code) {
        400 -> if ("Content Exists Risk" in rawBody) "文本未通过内容审核" else "没有可朗读的文本或请求参数无效"
        429 -> "语音合成并发已达上限"
        503 -> "语音合成服务繁忙"
        504 -> "语音合成超时"
        else -> HttpFailure.message(response.code)
    } else HttpFailure.message(response.code)
    val detail = if (protocol == VoiceProtocol.Qwen || protocol == VoiceProtocol.Gemini) {
        null
    } else {
        HttpFailure.extractErrorDetail(rawBody)
    }
    return "${protocol.label}：$message" + if (detail.isNullOrBlank()) "" else "｜$detail"
}

// OpenAI 兼容 /audio/speech 请求体：只发四键（最小请求 = 最大兼容）；voice 为空不写键
// 阶跃复用四键并显式带语种，其余调用保持原有请求。
internal fun buildTtsBody(
    modelName: String,
    voice: String,
    text: String,
    responseFormat: String,
    language: String? = null,
): JsonObject = buildJsonObject {
    put("model", modelName)
    put("input", text)
    if (voice.isNotBlank()) put("voice", voice)
    put("response_format", responseFormat)
    if (language != null) put("language", language)
}

// MiMo TTS 请求体：chat/completions 形态。**角色是硬规则**（官方 speech-synthesis-v2.5 文档）：
// 合成目标文本必须住 role=assistant 的 content（放 user 会被当成「指令」而非播报内容）；
// user 消息才是可选指令位（风格/音色描述，voicedesign 模型必填），无指令时整条不发；
// 音色/容器进顶层 audio 键；voice 为空省略
internal fun buildMiMoTtsBody(
    modelName: String,
    voice: String,
    text: String,
    responseFormat: String,
    instruction: String = "",
    stream: Boolean = false,
): JsonObject = buildJsonObject {
    put("model", modelName)
    put(
        "messages",
        buildJsonArray {
            // 指令在前（user），目标文本在后（assistant）——顺序即对话形状
            if (instruction.isNotBlank()) {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", instruction)
                    },
                )
            }
            add(
                buildJsonObject {
                    put("role", "assistant")
                    put("content", text)
                },
            )
        },
    )
    put(
        "audio",
        buildJsonObject {
            put("format", responseFormat)
            if (voice.isNotBlank()) put("voice", voice)
        },
    )
    put("stream", stream)
}

// MiMo TTS 响应解析：choices[0].message.audio.data = base64 音频；缺键给可读错误
internal fun parseMiMoTtsAudio(raw: ByteArray): ByteArray {
    val root = runCatching {
        Json { ignoreUnknownKeys = true }.parseToJsonElement(String(raw)).jsonObject
    }.getOrElse { error("MiMo 语音合成响应不是 JSON（检查该服务的端点与协议是否匹配）") }
    val data = runCatching {
        root["choices"]!!.jsonArray[0].jsonObject["message"]!!
            .jsonObject["audio"]!!.jsonObject["data"]!!.jsonPrimitive.content
    }.getOrElse { error("MiMo 语音合成响应缺音频字段（choices[0].message.audio.data）") }
    return runCatching { Base64.getDecoder().decode(data) }.getOrElse {
        error("MiMo 语音合成的音频不是合法 base64（响应可能被网关截断）")
    }
}
