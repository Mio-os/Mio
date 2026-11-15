package com.mine.minechat.core.network.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

// 语音识别客户端：按协议查表取形态（AsrRequestShape.of）+ 统一发请求；加新服务只需在 of() 加一行
class AsrRepositoryImpl(
    http: HttpClients,
) : AsrRepository {

    // 共享连接池派生：读超时 120s（长音频转写是「等一个结果」）
    private val client = http.derived(readTimeoutSeconds = 120)

    private val json = Json { ignoreUnknownKeys = true }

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
        if (provider.type != ProviderType.OpenAI) {
            error("语音识别目前仅支持 OpenAI 兼容类型的提供商（当前：${provider.type.name}）")
        }

        // 查表：不支持「一次性 HTTP 取结果」形态时给可读错误
        val shape = AsrRequestShape.of(protocol)
            ?: error("协议「${protocol.label}」暂不支持语音识别（该协议为流式/异步形态，尚未实现）")

        // 文件名兜底扩展名：部分服务端靠它判容器格式
        val name = fileName.fixExtensionHint()
        // 语种折算到该协议认的取值
        val lang = normalizeLanguage(protocol, language)

        val request = Request.Builder()
            .url(Endpoint.baseUrl(provider) + Endpoint.path(provider))
            .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
            .post(shape.body(modelName, audio, name, lang, prompt))
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("${HttpFailure.message(response.code)}｜语音识别（${protocol.label}）：${text.take(400)}")
            }
            parseAsrResponse(protocol, text)
        }
    }
}

// 语种折算（纯函数）：MiMo 只认 auto/zh/en 故折算；OpenAI 兼容原样透传
internal fun normalizeLanguage(protocol: VoiceProtocol, language: String): String = when (protocol) {
    VoiceProtocol.MiMo -> when (language.lowercase().take(2)) {
        "zh" -> "zh"
        "en" -> "en"
        else -> "auto"
    }
    VoiceProtocol.OpenAICompat -> language
    else -> error("所选协议不支持语音识别")
}

// 响应解析：按协议选解析器（纯函数）
internal fun parseAsrResponse(protocol: VoiceProtocol, raw: String): String = when (protocol) {
    VoiceProtocol.OpenAICompat -> parseOpenAiCompatTranscription(raw)
    VoiceProtocol.MiMo -> parseChatCompletionText(raw)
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

// 旧名兼容别名（行为同 parseOpenAiCompatTranscription）
internal fun parseTranscription(raw: String): String = parseOpenAiCompatTranscription(raw)
