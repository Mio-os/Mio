package com.mine.mio.core.network.voice

import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.network.debug.PrivateRequestBody
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.MAX_SSE_LINE_BYTES
import com.mine.mio.core.network.http.boundedLines
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.UUID

// 一次上传一条录音，返回可回填草稿的完整转写。
class AsrRepositoryImpl internal constructor(
    private val client: OkHttpClient,
    private val nativeClient: OkHttpClient,
) : AsrRepository {
    constructor(http: HttpClients) : this(
        http.derived(readTimeoutSeconds = 120),
        http.derived(readTimeoutSeconds = 120) {
            retryOnConnectionFailure(false)
            followRedirects(false)
        },
    )

    override suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
        protocol: VoiceProtocol,
    ): String = withContext(Dispatchers.IO) {
        require(audio.isNotEmpty()) { "待识别音频为空" }
        require(provider.type == ProviderType.OpenAI) { "语音识别需要专用语音配置" }
        val request = buildAsrRequest(provider, protocol, modelName, audio, fileName, language, prompt)
        val transport = when (protocol) {
            VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo -> client
            else -> nativeClient
        }
        transport.readAsr(request, protocol)
    }
}

internal fun buildAsrRequest(
    provider: Provider,
    protocol: VoiceProtocol,
    model: String,
    audio: ByteArray,
    fileName: String,
    language: String,
    prompt: String,
): Request {
    val shape = AsrRequestShape.of(protocol) ?: error("协议「${protocol.label}」不支持语音识别")
    return Request.Builder()
        .url(Endpoint.url(provider))
        .tag(PrivateRequestBody::class.java, PrivateRequestBody)
        .apply {
            if (protocol == VoiceProtocol.Doubao) {
                header("X-Api-Key", provider.apiKey.trim())
                header("X-Api-Resource-Id", model)
                header("X-Api-Request-Id", UUID.randomUUID().toString())
                header("X-Api-Sequence", "-1")
            } else {
                Auth.headers(provider).forEach { (key, value) -> header(key, value) }
                if (protocol == VoiceProtocol.StepFun) header("Accept", "text/event-stream")
            }
        }
        .post(shape.body(model, audio, fileName.fixExtensionHint(), normalizeLanguage(protocol, language), prompt))
        .build()
}

private suspend fun OkHttpClient.readAsr(request: Request, protocol: VoiceProtocol): String =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(IOException("${protocol.label} 语音识别连接失败：${e.message}", e)))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use { decodeAsr(protocol, it) } })
            }
        })
    }

internal fun decodeAsr(protocol: VoiceProtocol, response: Response): String {
    check(response.isSuccessful) {
        val rawBody = runCatching { response.peekBody(64L * 1024L).string() }.getOrDefault("")
        val detail = HttpFailure.extractErrorDetail(rawBody)
        val base = "${HttpFailure.message(response.code)}｜语音识别（${protocol.label}）"
        if (detail != null) "$base：$detail" else base
    }
    return when (protocol) {
        VoiceProtocol.Doubao -> readDoubaoAsr(response)
        VoiceProtocol.StepFun -> readStepFunAsr(response.body.source().boundedLines(MAX_SSE_LINE_BYTES))
        else -> parseAsrResponse(protocol, response.body.readUtf8Bounded(MAX_ASR_RESPONSE_BYTES, "${protocol.label} 语音识别"))
    }
}

internal const val MAX_ASR_RESPONSE_BYTES = 4L * 1024 * 1024

// 语种折算（纯函数）：MiMo 只认 auto/zh/en 故折算；OpenAI 兼容原样透传
internal fun normalizeLanguage(protocol: VoiceProtocol, language: String): String = when (protocol) {
    VoiceProtocol.MiMo -> when (language.lowercase().take(2)) {
        "zh" -> "zh"
        "en" -> "en"
        else -> "auto"
    }
    VoiceProtocol.OpenAICompat -> language
    VoiceProtocol.DeepSeek, VoiceProtocol.Qwen, VoiceProtocol.Doubao -> ""
    VoiceProtocol.StepFun -> language.lowercase().substringBefore('-')
        .takeIf { it in setOf("zh", "en", "ja", "ko", "fr", "es") } ?: "zh"
    else -> error("所选协议不支持语音识别")
}

// 响应解析：按协议选解析器（纯函数）
internal fun parseAsrResponse(protocol: VoiceProtocol, raw: String): String = when (protocol) {
    VoiceProtocol.OpenAICompat -> parseOpenAiCompatTranscription(raw)
    VoiceProtocol.MiMo, VoiceProtocol.Qwen -> parseChatCompletionText(raw)
    VoiceProtocol.DeepSeek -> parseDeepSeekAsrText(raw)
    else -> error("所选协议不支持语音识别")
}

// OpenAI 兼容响应 → 纯文字：JSON 且含 text 取该字段，其余当纯文本
internal fun parseOpenAiCompatTranscription(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val asObject = runCatching { jsonForParse.parseToJsonElement(trimmed).jsonObject }.getOrNull()
    val fromJson = asObject?.get("text")?.jsonPrimitive?.contentOrNull
    if (fromJson != null) return fromJson.trim()
    return trimmed
}

// chat 补全响应 → 纯文字（MiMo）：content 为字符串或内容块数组；取不到返回空串
internal fun parseChatCompletionText(raw: String): String {
    val obj = runCatching { jsonForParse.parseToJsonElement(raw.trim()).jsonObject }.getOrNull()
        ?: return ""
    val content = obj["choices"]
        ?.jsonArray?.firstOrNull()
        ?.jsonObject?.get("message")
        ?.jsonObject?.get("content")
        ?: return ""

    (content as? JsonPrimitive)?.contentOrNull?.let { return it.trim() }

    val blocks = runCatching { content.jsonArray }.getOrNull() ?: return ""
    return blocks.mapNotNull { block ->
        runCatching { block.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }.joinToString("").trim()
}

private val jsonForParse = Json { ignoreUnknownKeys = true }

// 补扩展名兜底：缺扩展名时补 .wav（兼容面最广的无损容器）
internal fun String.fixExtensionHint(): String =
    if (contains('.')) this else "$this.wav"
