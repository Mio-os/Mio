package com.mine.minechat.core.network.imagegen.advanced

import kotlinx.serialization.json.*

internal object DashScopeQwenImageAdapter : ImageWireFormat {
    override val path = "services/aigc/multimodal-generation/generation"
    private val imagePath = Regex("/output/choices/[0-9]+/message/content/[0-9]+/image")
    override fun body(model: String, prompt: String, size: String) = buildJsonObject {
        put("model", model)
        putJsonObject("input") { putJsonArray("messages") { addJsonObject {
            put("role", "user"); putJsonArray("content") { addJsonObject { put("text", prompt) } }
        } } }
        putJsonObject("parameters") { put("size", size); put("n", 1) }
    }
    override fun imageField(path: String) = when {
        path == "/code" -> ImageField.ERROR
        imagePath.matches(path) -> ImageField.URL
        else -> null
    }
}
