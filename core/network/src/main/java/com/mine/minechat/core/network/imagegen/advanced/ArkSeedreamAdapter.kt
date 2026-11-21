package com.mine.minechat.core.network.imagegen.advanced

import kotlinx.serialization.json.*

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
