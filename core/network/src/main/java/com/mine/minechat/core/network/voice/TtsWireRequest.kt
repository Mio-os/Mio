package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.UUID

internal fun ttsPost(
    provider: Provider,
    protocol: VoiceProtocol,
    model: String,
    voice: String,
    text: String,
    format: String,
    instruction: String,
    stream: Boolean = false,
): Request {
    val url = Endpoint.url(provider).toHttpUrl().newBuilder()
    val request = Request.Builder()
    when (protocol) {
        VoiceProtocol.ElevenLabs -> {
            val index = url.build().pathSegments.indexOf("{voice_id}")
            require(index >= 0) { "ElevenLabs 端点路径须包含 {voice_id}" }
            require(voice.isNotBlank()) { "ElevenLabs 未填音色 ID" }
            url.setPathSegment(index, voice).setQueryParameter("output_format", "mp3_44100_128")
            request.header("xi-api-key", provider.apiKey.trim())
        }
        VoiceProtocol.Gemini -> request.header("x-goog-api-key", provider.apiKey.trim())
        VoiceProtocol.Doubao -> request
            .header("X-Api-Key", provider.apiKey.trim())
            .header("X-Api-Resource-Id", model)
            .header("X-Api-Request-Id", UUID.randomUUID().toString())
        else -> {
            Auth.headers(provider).forEach { (key, value) -> request.header(key, value) }
            if (protocol == VoiceProtocol.FishAudio) request.header("model", model)
        }
    }
    val payload = ttsPayload(protocol, model, voice.ifBlank { protocol.defaultVoice }, text, format, instruction, stream)
        .toString().toByteArray(Charsets.UTF_8)
    if (protocol == VoiceProtocol.DeepSeek) {
        require(text.length <= protocol.maxTtsSegmentChars && payload.size <= 64 * 1024) {
            "DeepSeek 单段文本超长，请缩短文本"
        }
    }
    if (stream) request.header("Accept", "text/event-stream")
    return request.url(url.build()).post(TtsJsonBody(payload)).build()
}

internal class TtsJsonBody(private val bytes: ByteArray) : RequestBody() {
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = bytes.size.toLong()
    // 合成可能计费，禁止 OkHttp 在收到可重试信号后重发。
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
}

private fun ttsPayload(
    protocol: VoiceProtocol,
    model: String,
    voice: String,
    text: String,
    format: String,
    instruction: String,
    stream: Boolean,
): JsonObject = when (protocol) {
    VoiceProtocol.Gemini -> geminiTtsBody(model, voice, text, instruction, stream)
    VoiceProtocol.OpenAICompat -> buildTtsBody(model, voice, text, format)
    VoiceProtocol.MiMo -> buildMiMoTtsBody(model, voice, text, format, instruction, stream)
    VoiceProtocol.StepFun -> buildTtsBody(model, voice, text, format, language = "zh")
    VoiceProtocol.DeepSeek -> buildJsonObject {
        put("text", text)
        put("voice_id", voice)
        put("format", format)
        put("filter_markdown", true)
    }
    VoiceProtocol.MiniMax -> buildJsonObject {
        put("text", text)
        put("model", model)
        put("stream", false)
        put("output_format", "hex")
        put("voice_setting", buildJsonObject { put("voice_id", voice) })
        put("audio_setting", buildJsonObject { put("format", format) })
    }
    VoiceProtocol.Qwen -> buildJsonObject {
        put("model", model)
        put("input", buildJsonObject {
            put("text", text)
            put("voice", voice)
        })
    }
    VoiceProtocol.Grok -> buildJsonObject {
        put("text", text)
        put("voice_id", voice)
        put("language", "auto")
        put("output_format", buildJsonObject { put("codec", format) })
    }
    VoiceProtocol.ElevenLabs -> buildJsonObject {
        put("text", text)
        put("model_id", model)
    }
    VoiceProtocol.FishAudio -> buildJsonObject {
        put("text", text)
        put("reference_id", voice)
        put("format", format)
    }
    VoiceProtocol.Doubao -> buildJsonObject {
        put("req_params", buildJsonObject {
            put("text", text)
            put("speaker", voice)
            put("audio_params", buildJsonObject { put("format", format) })
        })
    }
}
