package com.mine.minechat.core.network.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.codec.request.MultipartForm
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 语音识别客户端：**按协议族分派**（见 [VoiceProtocol]）。
 *
 * | 协议 | 端点 | 载体 |
 * |---|---|---|
 * | [VoiceProtocol.OpenAICompat] | `/audio/transcriptions` | multipart 文件 |
 * | [VoiceProtocol.XiaomiMiMo] | `/chat/completions` | JSON + base64 data URL |
 *
 * ## 为什么必须分派而不是只改路径
 *
 * 小米 MiMo 的 ASR 走 chat/completions（不是 transcriptions），音频是 base64 塞进
 * 多模态 content（不是 multipart），语种在 `asr_options.language`（不是顶层）。
 * **报文结构完全不同**——只换 path 必 400。故协议是配置里的一等字段。
 *
 * ## 响应解析也分派
 *
 * OpenAI 兼容回 `{text}`（或纯文本），小米回 chat 补全形状 `choices[0].message.content`。
 * 两者不通用，故各走各的解析器。
 */
class AsrRepositoryImpl(
    http: HttpClients,
) : AsrRepository {

    // 共享连接池。读超时 120s：长音频转写可能几十秒；转写是「等一个结果」，不是交互中逐步输出。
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

        when (protocol) {
            VoiceProtocol.OpenAICompat -> transcribeOpenAiCompat(
                provider = provider,
                modelName = modelName,
                audio = audio,
                fileName = fileName,
                language = language,
                prompt = prompt,
            )
            VoiceProtocol.XiaomiMiMo -> transcribeXiaomi(
                provider = provider,
                modelName = modelName,
                audio = audio,
                fileName = fileName,
                language = language,
            )
        }
    }

    // ---- OpenAI 兼容：multipart ----

    private fun transcribeOpenAiCompat(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
    ): String {
        // 分片顺序：file 在前（部分服务端边收边解码，先见到文件更顺）
        val parts = buildList {
            add(MultipartForm.file("file", audio, fileName.fixExtensionHint()))
            add(MultipartForm.text("model", modelName))
            // 可选字段一律「有值才放」：空串放进 multipart 时有的服务报 400、有的当没传
            if (language.isNotBlank()) add(MultipartForm.text("language", language))
            if (prompt.isNotBlank()) add(MultipartForm.text("prompt", prompt))
        }

        val request = Request.Builder()
            .url(Endpoint.baseUrl(provider) + Endpoint.path(provider))
            .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
            .post(MultipartForm.build(parts))
            .build()

        return client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("${HttpFailure.message(response.code)}｜语音识别：${text.take(400)}")
            }
            parseTranscription(text)
        }
    }

    // ---- 小米 MiMo：JSON + base64 ----

    private fun transcribeXiaomi(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
    ): String {
        // 语种在小米这里只认 auto/zh/en；其它值（如 zh-CN、yue）会让服务端报错，
        // 故折算到它认的三档，而不是原样透传。
        val lang = when (language.lowercase().take(2)) {
            "zh" -> "zh"
            "en" -> "en"
            else -> "auto"
        }
        val body = XiaomiMiMoAsr.buildBody(modelName, audio, fileName, lang)

        val request = Request.Builder()
            .url(Endpoint.baseUrl(provider) + Endpoint.path(provider))
            .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
            .post(
                json.encodeToString(JsonObject.serializer(), body)
                    .toRequestBody("application/json".toMediaType()),
            )
            .build()

        return client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("${HttpFailure.message(response.code)}｜语音识别（小米 MiMo）：${text.take(400)}")
            }
            val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse {
                error("小米 MiMo 返回非 JSON：${text.take(200)}")
            }
            XiaomiMiMoAsr.parseText(obj)
        }
    }
}

/**
 * OpenAI 兼容响应 → 纯文字（纯函数，JVM 可测）。
 *
 * 两条路径：JSON 且含 `text` → 取该字段；其余一律当纯文本返回。
 * 不做 SRT/VTT 解析（本层刻意不传 `response_format`，见类 KDoc）。
 */
internal fun parseTranscription(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val asObject = runCatching { jsonForParse.parseToJsonElement(trimmed).jsonObject }.getOrNull()
    val fromJson = asObject?.get("text")?.jsonPrimitive?.contentOrNull
    if (fromJson != null) return fromJson.trim()
    return trimmed
}

private val jsonForParse = Json { ignoreUnknownKeys = true }

/**
 * 补扩展名兜底：服务端可能靠文件名判格式，裸 `audio` 部分会 400。
 * 缺扩展名时补 `.wav`——兼容面最广的无损容器，猜它比猜 mp3 更不容易被按错误解码器解。
 */
internal fun String.fixExtensionHint(): String =
    if (contains('.')) this else "$this.wav"
