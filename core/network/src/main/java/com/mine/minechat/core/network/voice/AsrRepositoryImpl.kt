package com.mine.minechat.core.network.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.network.codec.request.MultipartForm
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * 语音识别客户端实现——OpenAI 兼容 `POST {base}/audio/transcriptions`（multipart）。
 *
 * 覆盖：OpenAI（whisper-1 / gpt-4o-transcribe）、硅基流动（SenseVoiceSmall / TeleSpeechASR）、
 * Groq、Mistral、以及自建 whisper.cpp / faster-whisper 服务。
 *
 * ## 架构位置
 *
 * 地址/鉴权/判错全走已有 `transport` 三件；请求体编码走新建的
 * `codec/request/MultipartForm`（**ASR 是它的第一个真实消费方**——传输层重构时刻意没提前建）。
 *
 * ## 响应形态（必须两种都收）
 *
 * OpenAI 兼容接口的 `response_format` 有五种（`json`/`text`/`srt`/`verbose_json`/`vtt`），
 * 且**各家默认值不同**：OpenAI 默认 `json`、部分兼容层默认 `text`、还有的固定回纯文本。
 * 故这里**不传 `response_format`**（用服务端默认），解析时**按内容嗅探**：
 * 能当 JSON 解且含 `text` 字段 → 取该字段；否则整段当纯文本。这样五种默认里
 * `json` / `text` 两种都能吃下，而这正是所有 ASR 服务的实际默认（`srt`/`vtt` 要显式请求）。
 *
 * ## 为什么不传 response_format
 *
 * 传了就要赌「这一家认哪个枚举值」。硅基流动的文档里根本没有该参数（只回 `{text}`），
 * 硬传可能被忽略也可能 400。不传 + 嗅探 = 一处代码吃下所有兼容层。
 */
class AsrRepositoryImpl(
    http: HttpClients,
) : AsrRepository {

    // 共享连接池。读超时 120s：长音频（1 小时上限）转写可能几十秒；
    // 与 chat 的首字节阈值同量级，比 TTS 宽松——转写是「等一个结果」，不是交互中的逐步输出。
    private val client = http.derived(readTimeoutSeconds = 120)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
    ): String = withContext(Dispatchers.IO) {
        require(audio.isNotEmpty()) { "待识别音频为空" }
        if (provider.type != ProviderType.OpenAI) {
            error("语音识别目前仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        }

        // 分片顺序：file 在前（部分服务端边收边解码，先见到文件更顺）
        val parts = buildList {
            add(MultipartForm.file("file", audio, fileName.fixExtensionHint()))
            add(MultipartForm.text("model", modelName))
            // 可选字段一律「有值才放」：空串放进 multipart 时有的服务报 400、有的当没传，
            // 不放最稳（MultipartForm.build 也会跳过空值，这里显式表达意图）。
            if (language.isNotBlank()) add(MultipartForm.text("language", language))
            if (prompt.isNotBlank()) add(MultipartForm.text("prompt", prompt))
        }

        val request = Request.Builder()
            // 端点走 provider.path（语音配置自带 effectivePath，默认 /audio/transcriptions）
            .url(Endpoint.baseUrl(provider) + Endpoint.path(provider))
            .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
            .post(MultipartForm.build(parts))
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // 先读文本再吐人话：ASR 失败常回 JSON 错误体（模型不存在 / 文件格式不支持），
                // 直接丢状态码会让用户不知道是自己填错了模型名还是服务挂了。
                error("${HttpFailure.message(response.code)}｜语音识别：${text.take(400)}")
            }
            parseTranscription(text)
        }
    }
}

/**
 * 响应文本 → 纯文字（纯函数，JVM 可测）。
 *
 * 两条路径：
 * 1. JSON 且含 `text` → 取该字段（OpenAI `json` / `verbose_json` 形态）；
 * 2. 其余一律当**纯文本**返回（`text` 形态；或某些兼容层直接吐一句中文）。
 *
 * **不做 SRT/VTT 解析**：那要显式 `response_format`，而本层刻意不传（见类 KDoc）。
 * 若服务端真回了字幕格式，用户会看到带时间码的文本——这是可接受的降级，
 * 比猜错格式直接抛异常好。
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
 * 补扩展名兜底：`MultipartForm` 要求文件名带扩展名（服务端据此判格式），
 * 但调用方可能只传 `"audio"` 这种裸名。缺扩展名时补 `.wav`——
 * **wav 是兼容面最广的无损容器**，猜它比猜 mp3 更不容易让服务端按错误解码器解。
 */
internal fun String.fixExtensionHint(): String =
    if (contains('.')) this else "$this.wav"
