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

/**
 * 语音识别客户端：**按协议查表取形态 + 统一发请求**。
 *
 * ## 设计要点（这是抽象是否成立的关键）
 *
 * 本类**不认识任何具体厂商**——它只做三件事：
 * 1. `AsrRequestShape.of(protocol)` 查表拿「这个协议怎么装音频」；
 * 2. 发一次 HTTP；
 * 3. 按响应形态解出文本。
 *
 * 报文差异（multipart / base64 JSON）住在 `AsrRequestShape` 的声明里，
 * 载体拼装住在 `codec/request` 的积木里。**加一家新服务 = 在 `of()` 里加一行**，
 * 不需要碰本文件。
 *
 * ## 为什么这次不再写 `when (protocol)` 分支体
 *
 * 上一版是 `when (protocol) { ... -> transcribeXiaomi(...) }`——每加一家多一个
 * 专属方法。那只是把「一厂商一条 if」从 `provider.type` 挪到了 `protocol` 上。
 * 现在 `when` 只在 `AsrRequestShape.of` 里出现一次，且每支只**构造一个声明对象**。
 */
class AsrRepositoryImpl(
    http: HttpClients,
) : AsrRepository {

    // 共享连接池。读超时 120s：长音频转写可能几十秒；转写是「等一个结果」，不逐步输出。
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

        // 查表：该协议不支持「一次性 HTTP 取结果」形态时给可读错误，而不是发一个必然失败的报文
        val shape = AsrRequestShape.of(protocol)
            ?: error("协议「${protocol.label}」暂不支持语音识别（该协议为流式/异步形态，尚未实现）")

        // 文件名兜底扩展名：部分服务端靠它判容器格式
        val name = fileName.fixExtensionHint()
        // 语种折算到该协议认的取值（小米只认 auto/zh/en；OpenAI 兼容接受更宽的 ISO-639-1）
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

/**
 * 语种折算（纯函数，可测）。
 *
 * - 小米 MiMo：只认 `auto` / `zh` / `en`，传 `zh-CN` / `yue` 会被服务端拒，故折算；
 * - OpenAI 兼容：接受 ISO-639-1，原样透传（调用方更懂自己要什么）。
 *
 * 折算放在本层而不是让调用方按协议判断：调用方传「我想用中文」，
 * **各协议怎么表达「中文」是协议层的事**。
 */
internal fun normalizeLanguage(protocol: VoiceProtocol, language: String): String = when (protocol) {
    VoiceProtocol.XiaomiMiMo -> when (language.lowercase().take(2)) {
        "zh" -> "zh"
        "en" -> "en"
        else -> "auto"
    }
    VoiceProtocol.OpenAICompat -> language
}

/**
 * 响应解析：**按协议选解析器**（纯函数，可测）。
 *
 * - OpenAI 兼容：`{text}` 或纯文本（本层刻意不传 `response_format`，故两种都收）；
 * - 小米 MiMo：chat 补全形状 `choices[0].message.content`（字符串或内容块数组）。
 */
internal fun parseAsrResponse(protocol: VoiceProtocol, raw: String): String = when (protocol) {
    VoiceProtocol.OpenAICompat -> parseOpenAiCompatTranscription(raw)
    VoiceProtocol.XiaomiMiMo -> parseChatCompletionText(raw)
}

/**
 * OpenAI 兼容响应 → 纯文字。
 *
 * JSON 且含 `text` → 取该字段；其余一律当纯文本返回。不做 SRT/VTT 解析
 * （本层不传 `response_format`）。
 */
internal fun parseOpenAiCompatTranscription(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val asObject = runCatching { jsonForParse.parseToJsonElement(trimmed).jsonObject }.getOrNull()
    val fromJson = asObject?.get("text")?.jsonPrimitive?.contentOrNull
    if (fromJson != null) return fromJson.trim()
    return trimmed
}

/**
 * chat 补全响应 → 纯文字（小米 MiMo）。
 *
 * 支持两种形状：`content` 为**字符串**（标准）或**内容块数组**（多模态包装）。
 * 取不到返回空串——「没识别出内容」不是错误。
 */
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

/**
 * 补扩展名兜底：服务端可能靠文件名判格式，裸 `audio` 部分会 400。
 * 缺扩展名时补 `.wav`——兼容面最广的无损容器。
 */
internal fun String.fixExtensionHint(): String =
    if (contains('.')) this else "$this.wav"

/** 保留旧名以兼容既有测试与调用点（行为同 [parseOpenAiCompatTranscription]）。 */
internal fun parseTranscription(raw: String): String = parseOpenAiCompatTranscription(raw)
