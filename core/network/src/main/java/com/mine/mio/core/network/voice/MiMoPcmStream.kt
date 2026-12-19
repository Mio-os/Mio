package com.mine.mio.core.network.voice

import com.mine.mio.core.network.codec.stream.SseFrame
import com.mine.mio.core.network.codec.stream.SseFrameDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Base64

internal fun readMiMoPcm(lines: Sequence<String>, emit: (ByteArray) -> Boolean) {
    var hasAudio = false
    for (line in lines) {
        when (val frame = SseFrameDecoder.decode(line)) {
            is SseFrame.Data -> {
                val event = runCatching { Json.parseToJsonElement(frame.payload) as JsonObject }
                    .getOrElse { error("MiMo 返回无效的流式语音事件") }
                (event["error"] as? JsonObject)?.let {
                    error("MiMo 流式语音合成失败：${it.text("message").orEmpty().take(200)}")
                }
                val choice = (event["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                val reason = choice.text("finish_reason")
                check(reason == null || reason == "stop") { "MiMo 流式语音合成提前终止（$reason）" }
                val delta = choice["delta"] as? JsonObject
                val data = (delta?.get("audio") as? JsonObject)?.text("data")
                if (!data.isNullOrEmpty()) {
                    val pcm = runCatching { Base64.getDecoder().decode(data) }
                        .getOrElse { error("MiMo 返回无效的 Base64 音频块") }
                    check(pcm.size % 2 == 0) { "MiMo PCM 音频块未按采样帧对齐" }
                    hasAudio = true
                    if (!emit(pcm)) return
                }
                if (reason == "stop") {
                    check(hasAudio) { "MiMo 没有返回可播放的音频" }
                    return
                }
            }
            SseFrame.Done -> {
                check(hasAudio) { "MiMo 没有返回可播放的音频" }
                return
            }
            SseFrame.Ignore, SseFrame.Blank, is SseFrame.EventType, is SseFrame.EventId -> Unit
        }
    }
    error("MiMo 音频连接提前结束")
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
