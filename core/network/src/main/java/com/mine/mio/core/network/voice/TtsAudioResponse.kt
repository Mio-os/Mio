package com.mine.mio.core.network.voice

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.mine.mio.core.network.http.OutboundUrlGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64

internal fun parseMiniMaxAudio(raw: String): ByteArray {
    val root = ttsResponseObject(raw, "MiniMax")
    val status = root["base_resp"]?.jsonObject ?: error("MiniMax 响应缺少业务状态")
    val code = status["status_code"]?.jsonPrimitive?.intOrNull ?: error("MiniMax 响应缺少状态码")
    check(code == 0) { "MiniMax 合成失败（$code）：${status["status_msg"]?.jsonPrimitive?.content.orEmpty()}" }
    val hex = root["data"]?.jsonObject?.get("audio")?.jsonPrimitive?.content
        ?: error("MiniMax 响应缺少音频")
    check(hex.length % 2 == 0) { "MiniMax 音频不是合法十六进制" }
    return ByteArray(hex.length / 2) { i ->
        val hi = hex[i * 2].digitToIntOrNull(16)
        val lo = hex[i * 2 + 1].digitToIntOrNull(16)
        check(hi != null && lo != null) { "MiniMax 音频不是合法十六进制" }
        ((hi shl 4) or lo).toByte()
    }
}

internal fun qwenAudioRequest(raw: String): Request {
    val root = ttsResponseObject(raw, "Qwen")
    val code = root["code"]?.jsonPrimitive?.content.orEmpty()
    check(code.isEmpty()) { "Qwen 合成失败（$code）" }
    val url = root["output"]?.jsonObject?.get("audio")?.jsonObject?.get("url")
        ?.jsonPrimitive?.content?.toHttpUrlOrNull() ?: error("Qwen 响应缺少有效的音频链接")
    // DashScope 非流式示例给出 HTTP OSS 签名链接：只对官方 OSS 主机升级协议，保留原始签名查询。
    val https = if (url.isHttps) url else {
        check(Regex("""dashscope-result-[a-z0-9-]+\.oss-[a-z0-9-]+\.aliyuncs\.com""").matches(url.host)) {
            "Qwen 返回了不支持的明文音频链接"
        }
        url.newBuilder().scheme("https").build()
    }
    check(https.username.isEmpty() && https.password.isEmpty()) { "Qwen 音频链接格式无效" }
    OutboundUrlGuard.checkUrl(https)?.let { error(it) }
    return Request.Builder().url(https).get().build()
}

private val doubaoJson = JsonFactory()

// 用 JSON 对象边界分帧，不能把任意 HTTP/TCP chunk 当成一条完整 JSON。
internal fun readDoubaoAudio(input: InputStream): ByteArray =
    doubaoJson.createParser(input).use { parser ->
        val audio = ByteArrayOutputStream()
        while (parser.nextToken() != null) {
            check(parser.currentToken() == JsonToken.START_OBJECT) { "豆包语音返回了无效的音频帧" }
            var code: Int? = null
            var message = ""
            var data: String? = null
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                val name = parser.currentName()
                val token = parser.nextToken()
                when (name) {
                    "code" -> if (token == JsonToken.VALUE_NUMBER_INT) code = parser.intValue
                    "message" -> if (token == JsonToken.VALUE_STRING) message = parser.text
                    "data" -> if (token == JsonToken.VALUE_STRING) data = parser.text
                }
                parser.skipChildren()
            }
            check(parser.currentToken() == JsonToken.END_OBJECT && code != null) { "豆包语音返回了无效的音频帧" }
            check(code == 0 || code == 20_000_000) { "豆包语音合成失败（$code）：${message.take(200)}" }
            if (!data.isNullOrEmpty()) {
                val bytes = runCatching { Base64.getDecoder().decode(data) }
                    .getOrElse { error("豆包语音返回了无效的 Base64 音频") }
                check(audio.size().toLong() + bytes.size <= TtsRepositoryImpl.MAX_TTS_AUDIO_BYTES) { "豆包语音音频体积超过上限" }
                audio.write(bytes)
            }
            if (code == 20_000_000) return@use audio.toByteArray()
        }
        error("豆包语音响应提前结束，未收到合成完成标记")
    }

private fun ttsResponseObject(raw: String, label: String): JsonObject =
    runCatching { Json.parseToJsonElement(raw).jsonObject }
        .getOrElse { error("$label 返回了无法识别的合成响应") }
