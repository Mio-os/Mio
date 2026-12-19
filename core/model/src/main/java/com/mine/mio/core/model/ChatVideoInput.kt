package com.mine.mio.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

enum class ChatChannelPreset(val title: String, val baseUrl: String) {
    DashScope("阿里云", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    Ark("火山方舟", "https://ark.cn-beijing.volces.com/api/v3"),
}

enum class VideoInputMode { Auto, Disabled, Enabled }
enum class VideoInputFormat { ChatVideoUrl, GeminiInline }

private val dashScopeHosts = setOf(
    "dashscope.aliyuncs.com",
    "dashscope-intl.aliyuncs.com",
    "dashscope-us.aliyuncs.com",
    "cn-hongkong.dashscope.aliyuncs.com",
)
private val workspaceHost = Regex(
    "[a-z0-9][a-z0-9-]*[.](cn-beijing|cn-hongkong|ap-southeast-1|us-east-1|ap-northeast-1)[.]maas[.]aliyuncs[.]com",
)
private val dashScopeVideoModels = setOf("qwen3.8-max", "qwen3-vl-plus")
private val arkVideoModels = setOf("doubao-seed-2-1-pro-260915")
private val geminiVideoModels = setOf("gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-pro")

private fun Provider.parsedEndpoint(): URI? =
    runCatching { URI(requestEndpoint()) }.getOrNull()

private fun Provider.officialChannel(): ChatChannelPreset? {
    val endpoint = parsedEndpoint() ?: return null
    if (type != ProviderType.OpenAI || endpoint.scheme != "https" ||
        (endpoint.port != -1 && endpoint.port != 443) || endpoint.userInfo != null
    ) return null
    val host = endpoint.host?.lowercase() ?: return null
    return when {
        endpoint.rawPath == "/compatible-mode/v1/chat/completions" &&
            (host in dashScopeHosts || workspaceHost.matches(host)) -> ChatChannelPreset.DashScope
        host == "ark.cn-beijing.volces.com" &&
            endpoint.rawPath == "/api/v3/chat/completions" -> ChatChannelPreset.Ark
        else -> null
    }
}

fun Provider.availableVideoInputFormat(): VideoInputFormat? = when (type) {
    ProviderType.OpenAI -> VideoInputFormat.ChatVideoUrl.takeUnless {
        parsedEndpoint()?.host.equals("api.openai.com", ignoreCase = true)
    }
    ProviderType.Google, ProviderType.GeminiInteractions -> VideoInputFormat.GeminiInline
    ProviderType.OpenAIResponses, ProviderType.Claude -> null
}

fun Provider.resolveVideoInput(model: ModelInfo): VideoInputFormat? {
    val format = availableVideoInputFormat() ?: return null
    return when (model.videoInputMode(this)) {
        VideoInputMode.Disabled -> null
        VideoInputMode.Enabled -> format
        VideoInputMode.Auto -> format.takeIf {
            when (officialChannel()) {
                ChatChannelPreset.DashScope -> model.wireId in dashScopeVideoModels
                ChatChannelPreset.Ark -> model.wireId in arkVideoModels
                null -> (type == ProviderType.Google || type == ProviderType.GeminiInteractions) &&
                    requestEndpoint() == type.defaultBaseUrl + type.defaultPath &&
                    model.wireId in geminiVideoModels
            }
        }
    }
}

internal fun ModelInfo.capabilities(): Map<String, JsonElement> =
    if (capabilityConfig.isBlank()) emptyMap()
    else runCatching { Json.decodeFromString<JsonObject>(capabilityConfig) }.getOrNull().orEmpty()

fun ModelInfo.videoInputMode(provider: Provider): VideoInputMode {
    val setting = capabilities()["chatVideoInput"] as? JsonObject ?: return VideoInputMode.Auto
    val endpoint = setting["endpoint"] as? JsonPrimitive
    if (endpoint?.content != provider.requestEndpoint()) return VideoInputMode.Auto
    return when ((setting["mode"] as? JsonPrimitive)?.content) {
        VideoInputMode.Enabled.name -> VideoInputMode.Enabled
        VideoInputMode.Disabled.name -> VideoInputMode.Disabled
        else -> VideoInputMode.Auto
    }
}

fun ModelInfo.withVideoInputMode(provider: Provider, mode: VideoInputMode): ModelInfo {
    val capabilities = capabilities().toMutableMap()
    if (mode == VideoInputMode.Auto) {
        capabilities.remove("chatVideoInput")
    } else {
        capabilities["chatVideoInput"] = JsonObject(mapOf(
            "endpoint" to JsonPrimitive(provider.requestEndpoint()),
            "mode" to JsonPrimitive(mode.name),
        ))
    }
    // 空对象是显式清除，避免 upsert 把空字符串判成导入时未提供配置。
    return copy(capabilityConfig = JsonObject(capabilities).toString())
}
