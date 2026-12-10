package com.mine.mio.core.network.imagegen.advanced

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// 高级生图 JSON 线协议适配器集合（Ark Seedream / DashScope Qwen / OpenAI Images）

internal object ArkSeedreamAdapter : ImageWireFormat {
    override val path = "images/generations"
    override fun body(model: String, prompt: String, size: String) = buildJsonObject {
        put("model", model); put("prompt", prompt); put("size", size); put("response_format", "b64_json")
    }
    override fun imageField(path: String) = when (path) {
        "/data/0/b64_json" -> ImageField.BASE64
        "/error", "/data/0/error" -> ImageField.ERROR
        else -> null
    }
}

internal object DashScopeQwenImageAdapter : ImageWireFormat {
    override val path = "services/aigc/multimodal-generation/generation"
    private val imagePath = Regex("/output/choices/[0-9]+/message/content/[0-9]+/image")
    override fun body(model: String, prompt: String, size: String) = buildJsonObject {
        put("model", model)
        putJsonObject("input") {
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") { addJsonObject { put("text", prompt) } }
                }
            }
        }
        putJsonObject("parameters") { put("size", size); put("n", 1) }
    }
    override fun imageField(path: String) = when {
        path == "/code" -> ImageField.ERROR
        imagePath.matches(path) -> ImageField.URL
        else -> null
    }
}

internal object OpenAiImagesAdapter : ImageWireFormat {
    override val path = "images/generations"
    override fun body(model: String, prompt: String, size: String) = buildJsonObject {
        put("model", model); put("prompt", prompt); put("size", size)
    }
    override fun imageField(path: String) = when (path) {
        "/data/0/b64_json" -> ImageField.BASE64
        "/data/0/url" -> ImageField.URL
        "/error" -> ImageField.ERROR
        else -> null
    }
}
