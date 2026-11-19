package com.mine.minechat.core.network.voice

import kotlinx.serialization.json.*

internal fun geminiTtsBody(model: String, voice: String, text: String, style: String, stream: Boolean) = buildJsonObject {
    put("model", model)
    put("stream", stream)
    putJsonArray("input") {
        addJsonObject {
            put("type", "user_input")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", text)
                    if (style.isNotBlank()) putJsonArray("annotations") {
                        addJsonObject { put("type", "speech_metadata"); put("style", style) }
                    }
                }
            }
        }
    }
    putJsonObject("response_format") { put("type", "audio") }
    putJsonObject("generation_config") {
        putJsonArray("speech_config") { addJsonObject { put("voice", voice) } }
    }
}
