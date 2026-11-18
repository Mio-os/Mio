package com.mine.minechat.core.network.imagegen.advanced

import kotlinx.serialization.json.*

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
