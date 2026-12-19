package com.mine.mio.core.network.voice

import com.mine.mio.core.network.codec.request.JsonBody
import com.mine.mio.core.network.codec.request.MultipartForm
import com.mine.mio.core.network.codec.stream.SseFrame
import com.mine.mio.core.network.codec.stream.SseFrameDecoder
import com.mine.mio.core.network.http.readUtf8Bounded
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.RequestBody
import okhttp3.Response
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

internal object DeepSeekAsrFile : AsrRequestShape {
    override val path = "/tools/asr"

    override fun body(
        model: String, audio: ByteArray, fileName: String, language: String, prompt: String,
    ): RequestBody {
        require(audio.size <= 8 * 1024 * 1024) { "DeepSeek 语音识别单段音频不能超过 8 MiB" }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        require(ext in setOf("wav", "ogg", "opus")) { "DeepSeek 语音识别只接受 PCM WAV 或 Ogg Opus" }
        if (ext == "wav") requireDeepSeekWavDuration(audio)
        return MultipartForm.build(listOf(MultipartForm.file("file", audio, fileName)))
    }
}

// Mio 的录音是 16 位 PCM WAV。按 fmt/data 声明计算时长，也支持包含辅助分块的 WAV。
private fun requireDeepSeekWavDuration(audio: ByteArray) {
    val wav = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN)
    val invalid = "DeepSeek 语音识别需要有效的 16 位 PCM WAV"
    require(audio.size >= 12 && wav.getInt(0) == 0x46464952 && wav.getInt(8) == 0x45564157) { invalid }
    var bytesPerSecond = 0
    var offset = 12
    while (offset + 8 <= audio.size) {
        val kind = wav.getInt(offset)
        val count = wav.getInt(offset + 4)
        val start = offset + 8
        require(count >= 0 && count <= audio.size - start) { invalid }
        when (kind) {
            0x20746d66 -> { // fmt
                require(count >= 16 && wav.getShort(start).toInt() == 1 && wav.getShort(start + 14).toInt() == 16) { invalid }
                bytesPerSecond = wav.getInt(start + 8)
            }
            0x61746164 -> { // data
                require(bytesPerSecond > 0 && count > 0) { invalid }
                require(count <= 120L * bytesPerSecond) { "DeepSeek 语音识别单段音频不能超过 120 秒" }
                return
            }
        }
        offset = start + count + (count and 1)
    }
    throw IllegalArgumentException(invalid)
}

internal object DoubaoAsrFile : AsrRequestShape {
    override val path = "/auc/bigmodel/recognize/flash"

    override fun body(
        model: String, audio: ByteArray, fileName: String, language: String, prompt: String,
    ): RequestBody = JsonBody.of(buildJsonObject {
        put("user", buildJsonObject { put("uid", "mio") })
        put("audio", buildJsonObject { put("data", Base64.getEncoder().encodeToString(audio)) })
        put("request", buildJsonObject {
            put("model_name", "bigmodel")
            put("enable_itn", true)
            put("enable_punc", true)
        })
    })
}

internal object StepFunAsrFile : AsrRequestShape {
    override val path = "/audio/asr/sse"

    override fun body(
        model: String, audio: ByteArray, fileName: String, language: String, prompt: String,
    ): RequestBody {
        val format = fileName.substringAfterLast('.', "").lowercase()
        require(format in setOf("wav", "ogg", "mp3", "m4a")) { "阶跃语音识别只接受 WAV、OGG、MP3 或 M4A" }
        return JsonBody.of(buildJsonObject {
            put("audio", buildJsonObject {
                put("data", Base64.getEncoder().encodeToString(audio))
                put("input", buildJsonObject {
                    put("transcription", buildJsonObject {
                        put("language", language)
                        put("model", model)
                    })
                    put("format", buildJsonObject { put("type", format) })
                })
            })
        })
    }
}

internal fun parseDeepSeekAsrText(raw: String): String =
    asrJsonObject(raw, "DeepSeek").requiredText("text", "DeepSeek")

internal fun readDoubaoAsr(response: Response): String {
    return when (val code = response.header("X-Api-Status-Code")) {
        "20000003" -> ""
        "20000000" -> {
            val raw = response.body.readUtf8Bounded(MAX_ASR_RESPONSE_BYTES, "豆包语音")
            val root = asrJsonObject(raw, "豆包语音")
            val result = root["result"] as? JsonObject ?: error("豆包语音响应缺少识别结果")
            result.requiredText("text", "豆包语音")
        }
        else -> error("豆包语音识别失败（${code ?: "缺少业务状态码"}）：${response.header("X-Api-Message").orEmpty().take(200)}")
    }
}

internal fun readStepFunAsr(lines: Sequence<String>): String {
    for (line in lines) {
        when (val frame = SseFrameDecoder.decode(line)) {
            is SseFrame.Data -> {
                val event = asrJsonObject(frame.payload, "阶跃星辰")
                when ((event["type"] as? JsonPrimitive)?.contentOrNull) {
                    "transcript.text.done" -> return event.requiredText("text", "阶跃星辰")
                    "error" -> error("阶跃语音识别失败：${(event["message"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(200)}")
                }
            }
            SseFrame.Done -> break
            SseFrame.Ignore, SseFrame.Blank, is SseFrame.EventType, is SseFrame.EventId -> Unit
        }
    }
    error("阶跃语音识别提前结束，未收到完整转写")
}

private fun asrJsonObject(raw: String, label: String): JsonObject =
    runCatching { Json.parseToJsonElement(raw) as JsonObject }
        .getOrElse { error("$label 返回了无法识别的转写响应") }

private fun JsonObject.requiredText(field: String, label: String): String =
    (this[field] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        ?: error("$label 响应缺少转写文本")
