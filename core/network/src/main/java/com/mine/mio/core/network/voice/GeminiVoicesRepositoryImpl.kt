package com.mine.mio.core.network.voice

import com.mine.mio.core.domain.repository.GeminiVoice
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.domain.repository.VoiceCreationUnconfirmed
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

class GeminiVoicesRepositoryImpl internal constructor(private val client: OkHttpClient) : GeminiVoicesRepository {
    constructor(http: HttpClients) : this(http.derived(readTimeoutSeconds = 120) {
        interceptors().clear()
        networkInterceptors().clear()
        retryOnConnectionFailure(false)
        followRedirects(false)
    })

    override suspend fun list(profile: VoiceProfile): List<GeminiVoice> {
        val voices = linkedMapOf<String, GeminiVoice>()
        val seen = mutableSetOf<String>()
        var token = ""
        var pages = 0
        do {
            check(++pages <= MAX_PAGES) { "Gemini 音色列表分页超过上限（最多 $MAX_PAGES 页）" }
            val url = endpoint(profile).addQueryParameter("type", "replicated").addQueryParameter("type", "prompted")
            if (token.isNotEmpty()) url.addQueryParameter("page_token", token)
            val page = read(request(profile).url(url.build()).get().build())
            for (entry in (page["voices"]?.jsonArray).orEmpty()) {
                val obj = entry.jsonObject
                if (obj["type"]?.jsonPrimitive?.content !in setOf("replicated", "prompted")) continue
                val voice = parseVoice(obj)
                voices[voice.id] = voice
            }
            token = page["next_page_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            check(token.isEmpty() || seen.add(token)) { "Gemini 音色列表返回重复分页" }
        } while (token.isNotEmpty())
        return voices.values.toList()
    }

    override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray): GeminiVoice =
        withContext(Dispatchers.IO) {
            require(name.isNotBlank() && sample.isNotEmpty() && consent.isNotEmpty()) { "请填写名称并提供两段录音" }
            fun audio(bytes: ByteArray) = buildJsonObject {
                put("mime_type", "audio/wav")
                put("data", Base64.getEncoder().encodeToString(bytes))
            }
            val payload = buildJsonObject {
                put("store", true)
                putJsonObject("voice") {
                    put("model", "gemini-3.8-flash-tts")
                    put("type", "replicated")
                    put("display_name", name.trim())
                    putJsonObject("replicated") {
                        put("source_audio", audio(sample))
                        put("consent_audio", audio(consent))
                    }
                }
            }
            val request = request(profile).url(endpoint(profile).build())
                .post(TtsJsonBody(payload.toString().toByteArray())).build()
            val response = read(request)
            runCatching { parseVoice(response) }.getOrElse { throw VoiceCreationUnconfirmed() }
                .let { if (response["display_name"]?.jsonPrimitive?.contentOrNull.isNullOrBlank())
                    it.copy(displayName = name.trim()) else it }
        }

    private fun endpoint(profile: VoiceProfile) =
        profile.effectiveBaseUrl.toHttpUrl().newBuilder().addPathSegments("v1beta/voices")

    private fun request(profile: VoiceProfile): Request.Builder {
        require(profile.apiKey.isNotBlank()) { "请填写 API Key" }
        return Request.Builder().header("x-goog-api-key", profile.apiKey.trim())
    }

    private fun parseVoice(obj: JsonObject): GeminiVoice {
        val id = obj["id"]?.jsonPrimitive?.content.orEmpty()
        check(id.startsWith("voice_")) { "Gemini 缺少云端音色 ID" }
        return GeminiVoice(id, obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { id },
            obj["type"]?.jsonPrimitive?.content.orEmpty())
    }

    private fun failureMessage(response: Response, creating: Boolean): String {
        // 只映射厂商错误类别，错误正文可能回显输入。
        val reason = response.peekBody(4096).string().lowercase()
        val detail = when (response.code) {
            400, 422 -> when {
                "consent" in reason -> "授权录音校验未通过，请由本人重新朗读声明"
                "audio" in reason || "sample" in reason -> "声音样本校验未通过"
                else -> "请检查请求参数"
            }
            401 -> "请检查 API Key"
            402, 403 -> if (creating) "请检查项目权限及 Paid Tier 1 资格" else "当前项目无权读取音色"
            429 -> "项目配额已用尽或请求过于频繁"
            else -> "音色服务拒绝请求"
        }
        return "Gemini HTTP ${response.code}，$detail"
    }

    private suspend fun read(request: Request): JsonObject = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val error = if (request.method == "POST") VoiceCreationUnconfirmed() else IOException("无法连接 Gemini 音色服务")
                continuation.resumeWith(Result.failure(error))
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        val creating = request.method == "POST"
                        if (creating && (it.code >= 500 || it.code == 408)) throw VoiceCreationUnconfirmed()
                        check(it.isSuccessful) { failureMessage(it, creating) }
                        val raw = it.body.readUtf8Bounded(MAX_VOICES_BODY_BYTES, "Gemini 音色")
                        runCatching { Json.parseToJsonElement(raw).jsonObject }
                            .getOrElse { if (creating) throw VoiceCreationUnconfirmed() else error("Gemini 音色响应不完整") }
                    }
                })
            }
        })
    }

    internal companion object {
        const val MAX_PAGES = 50
        const val MAX_VOICES_BODY_BYTES = 4L * 1024 * 1024
    }
}
