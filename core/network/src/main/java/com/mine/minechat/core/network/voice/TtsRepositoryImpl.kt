package com.mine.minechat.core.network.voice

import com.mine.minechat.core.domain.repository.TtsRepository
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

// 语音合成客户端（L1 配置级协议族，OpenAI 兼容 POST {base}/audio/speech + MiMo chat 形态）；非流式整段返回字节
class TtsRepositoryImpl(
    http: HttpClients,
) : TtsRepository {

    // 共享连接池派生：建连/写沿用基座，读超时 60s（语音是交互中的等待，不宜过长）
    private val client = http.derived(readTimeoutSeconds = 60)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String,
        protocol: VoiceProtocol,
    ): ByteArray = withContext(Dispatchers.IO) {
        require(text.isNotBlank()) { "待合成文本为空" }
        // 语音协议族只有 OpenAI 形态的鉴权与端点约定；Claude/Gemini 无 TTS 端点，显式拒绝
        if (provider.type != ProviderType.OpenAI) {
            error("语音合成目前仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        }
        when (protocol) {
            VoiceProtocol.OpenAICompat -> postAudio(
                // 端点走 provider.path（默认 /audio/speech），不硬编码路径
                url = Endpoint.baseUrl(provider) + Endpoint.path(provider),
                provider = provider,
                payload = buildTtsBody(modelName, voice, text, responseFormat),
            )

            VoiceProtocol.MiMo -> postAudio(
                url = Endpoint.baseUrl(provider) + Endpoint.path(provider),
                provider = provider,
                payload = buildMiMoTtsBody(modelName, voice, text, responseFormat),
                decode = ::parseMiMoTtsAudio,
            )
        }
    }

    // 执行 POST 并取回音频字节；[decode] 缺省 = 二进制直返（MiMo 传 JSON base64 解码）
    private fun postAudio(
        url: String,
        provider: Provider,
        payload: JsonObject,
        decode: (ByteArray) -> ByteArray = { it },
    ): ByteArray =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { response ->
            // 非 2xx：先读文本再吐人话——语音端点失败常回 JSON 错误体
            if (!response.isSuccessful) {
                val detail = response.body?.string().orEmpty().take(400)
                error("${HttpFailure.message(response.code)}｜语音合成：$detail")
            }
            val bytes = decode(response.body?.bytes() ?: ByteArray(0))
            if (bytes.isEmpty()) error("语音合成返回空音频（检查模型名与音色是否被该服务支持）")
            bytes
        }
}

// OpenAI 兼容 /audio/speech 请求体：只发四键（最小请求 = 最大兼容）；voice 为空不写键
internal fun buildTtsBody(
    modelName: String,
    voice: String,
    text: String,
    responseFormat: String,
): JsonObject = buildJsonObject {
    put("model", modelName)
    put("input", text)
    if (voice.isNotBlank()) put("voice", voice)
    put("response_format", responseFormat)
}

// MiMo TTS 请求体：chat/completions 形态——文本进 user message，音色/容器收进顶层 audio 键；voice 为空省略
internal fun buildMiMoTtsBody(
    modelName: String,
    voice: String,
    text: String,
    responseFormat: String,
): JsonObject = buildJsonObject {
    put("model", modelName)
    put(
        "messages",
        buildJsonArray {
            add(
                buildJsonObject {
                    put("role", "user")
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
