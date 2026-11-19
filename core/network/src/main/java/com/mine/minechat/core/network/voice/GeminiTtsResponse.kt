package com.mine.minechat.core.network.voice

import kotlinx.serialization.json.*
import java.util.Base64

private fun parseObject(json: String) = runCatching { Json.parseToJsonElement(json).jsonObject }
    .getOrElse { error("Gemini 返回无效的语音响应") }

private fun decodeAudio(data: String) = runCatching { Base64.getDecoder().decode(data) }
    .getOrElse { error("Gemini 返回无效的音频编码") }

internal fun readGeminiWav(json: String): ByteArray {
    val steps = parseObject(json)["steps"] as? JsonArray ?: error("Gemini 缺少语音输出")
    val audio = steps.map { it.jsonObject }.filter { it["type"]?.jsonPrimitive?.content == "model_output" }
        .flatMap { (it["content"] as? JsonArray).orEmpty() }.map { it.jsonObject }
        .lastOrNull { it["type"]?.jsonPrimitive?.content == "audio" }
    val data = audio?.get("data")?.jsonPrimitive?.content ?: error("Gemini 缺少音频数据")
    return checkTtsWav(decodeAudio(data), "Gemini")
}

internal fun readGeminiPcm(lines: Sequence<String>, emit: (ByteArray) -> Boolean) {
    var lastByte: Byte? = null
    var hasAudio = false
    val data = StringBuilder()
    for (line in lines) {
        if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.substring(5).removePrefix(" "))
            continue
        }
        if (line.isNotEmpty() || data.isEmpty()) continue
        val event = parseObject(data.toString())
        data.clear()
        when ((event["event_type"] ?: event["type"])?.jsonPrimitive?.content) {
            "error", "interaction.failed", "interaction.cancelled" -> error("Gemini 语音合成失败，请检查模型、音色及项目权限")
            "interaction.completed" -> {
                val status = (event["interaction"] as? JsonObject)?.get("status")?.jsonPrimitive?.content
                check(status == null || status == "completed") { "Gemini 合成未完成" }
                check(hasAudio && lastByte == null) { "Gemini 未返回完整音频" }
                return
            }
            "step.delta" -> {
                val delta = event["delta"] as? JsonObject ?: continue
                if (delta["type"]?.jsonPrimitive?.content != "audio") continue
                val encoded = delta["data"]?.jsonPrimitive?.content ?: continue
                val bytes = decodeAudio(encoded)
                val joined = lastByte?.let { byteArrayOf(it) + bytes } ?: bytes
                val count = joined.size and -2
                lastByte = if (joined.size == count) null else joined.last()
                if (count > 0) {
                    hasAudio = true
                    if (!emit(if (count == joined.size) joined else joined.copyOf(count))) return
                }
            }
        }
    }
    error("Gemini 音频连接提前结束")
}
