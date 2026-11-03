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

/**
 * 语音合成客户端实现——**L1 配置级协议族**（OpenAI 兼容 `POST {base}/audio/speech`）。
 *
 * 覆盖范围：OpenAI 官方、硅基流动（CosyVoice2 / MOSS-TTSD）、以及一切同路径同鉴权的兼容层与自建部署。
 * 它们的差异只在**请求字段超集/子集**（硅基流动多 `gain`/`sample_rate` 且无 `instructions`），
 * 属 `design/功能/网络传输层模块化/方案.md` §5.1 的 L1：**改载荷即可，不动传输层**。
 *
 * ## 架构验收记录（本文件就是 B6 的判据）
 *
 * 写这个实现时**没有新增任何 transport / codec 文件**，全部靠已有三件：
 * - 地址 → [Endpoint.baseUrl]（用户可填自部署 baseUrl，空则回落 OpenAI 默认）
 * - 鉴权 → [Auth.headers]（Bearer；若哪天接 MiniMax/ElevenLabs 才需要动 Auth）
 * - 判错 → [HttpFailure.message]
 *
 * **响应载体直接 `body.bytes()` 读二进制**——没有为「二进制响应」建 `BinaryResponse` 抽象件。
 * 理由：一个 `response.body.bytes()` 调用不构成需要抽象的复杂度；等语音流式（SSE 分片音频）
 * 真正落地、且**出现第二个消费方**时再说。这正是方案 §3.3 里「不提前建空接口」的落地。
 *
 * ## 与流式 TTS 的关系（知情项）
 *
 * 当前只做**非流式**：整段合成完再返回字节。流式（`stream:true` → SSE 分片 base64）需要播放层
 * 边收边播才有意义；播放管线还没影，此时做流式只是把复杂度前置。届时复用
 * `codec/stream/SseFrameDecoder` 分帧即可（它已按「帧层不认识业务」设计好）。
 */
class TtsRepositoryImpl(
    http: HttpClients,
) : TtsRepository {

    // 共享连接池：建连/写超时沿用 base（30s/30s）。读超时给 60s——
    // 长文本合成可能要十几秒（MiniMax 官方建议 >3000 字符改流式），但比生图的 120s 短：
    // 语音是**交互中**的等待，超时过长等于让用户干等。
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
        // 语音协议族只有 OpenAI 形态的鉴权与端点约定（OpenAI 兼容与 MiMo 同走 Bearer + JSON）。
        // Claude/Gemini 提供商没有 TTS 端点，显式拒绝而不是拿默认地址乱打——报错要能让人知道该去哪配。
        if (provider.type != ProviderType.OpenAI) {
            error("语音合成目前仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        }
        when (protocol) {
            VoiceProtocol.OpenAICompat -> postAudio(
                // 端点走 provider.path（语音配置自带 effectivePath，默认 /audio/speech）；
                // 不再硬编码路径——否则用户在语音配置里改 path 会被这里静默无视。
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

    /**
     * 执行 POST 并取回**音频字节**。
     *
     * [decode] 缺省 = **二进制直返**（OpenAI 兼容形态，恒等）；MiMo 传 JSON base64 解码。
     * 与其它能力的 `post()` 差别只在响应载体，故**没有**为它单独抽公共件：
     * 判错与非 2xx 的处理两族一致（先读文本再吐人话），差异收敛在最后一行取字节。
     */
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
            // 非 2xx：先读文本再吐人话——语音端点失败时常回 JSON 错误体，直接当音频返回会让上层拿到
            // 一坨「看起来是音频」的字节，播放时才发现无声，排查成本极高。
            if (!response.isSuccessful) {
                val detail = response.body?.string().orEmpty().take(400)
                error("${HttpFailure.message(response.code)}｜语音合成：$detail")
            }
            val bytes = decode(response.body?.bytes() ?: ByteArray(0))
            if (bytes.isEmpty()) error("语音合成返回空音频（检查模型名与音色是否被该服务支持）")
            bytes
        }
}

/**
 * 请求体纯函数（JVM 可测）：OpenAI 兼容 `/audio/speech` 的四键。
 *
 * 只发**四键**（model / input / voice / response_format）：`speed` 之类各家支持度不一，
 * 默认值差异会让同一段文本在不同服务上语速不同；`instructions` 仅 gpt-4o-mini-tts 系支持，
 * 发了老模型会 400。最小请求 = 最大兼容（与生图那条同口径）。
 *
 * [voice] 为空时**不写该键**（让服务端用自己的默认音色），而不是写空串——
 * 空串在部分兼容层会被当成「查找名为空串的音色」而直接 400。
 */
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

/**
 * MiMo TTS 请求体纯函数（JVM 可测）：`chat/completions` 形态——
 * 待合成文本 = 一条 `role: user` 的 message，音色/容器收进顶层 `audio` 键
 * （官方 Python SDK 同款：`audio: {format, voice}`，预置音色 mimo_default / Mia / Chloe…）。
 *
 * [voice] 为空时**省略 voice 键**（与 [buildTtsBody] 同口径：空串会被当「查找名为空串的音色」）。
 * 不带 stream（非流式整段取回，本层无播放层不消分片）。
 */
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

/**
 * MiMo TTS 响应解析纯函数（JVM 可测）：`choices[0].message.audio.data` = base64 音频。
 *
 * JSON 而非二进制直返——发到 OpenAI 兼容端点的响应形状不会有这层结构，故缺键 = 可读错误
 * （报「检查协议与服务是否匹配」，而不是把 JSON 当音频塞给播放层）。
 */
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
