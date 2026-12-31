package com.mine.mio.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

enum class ChatChannelPreset(val title: String, val baseUrl: String) {
    DashScope(ProviderCatalogGenerated.dashScopeTitle, ProviderCatalogGenerated.dashScopeBaseUrl),
    Ark(ProviderCatalogGenerated.arkTitle, ProviderCatalogGenerated.arkBaseUrl),
}

enum class VideoInputMode { Auto, Disabled, Enabled }
enum class VideoInputFormat { ChatVideoUrl, GeminiInline }

private fun Provider.parsedEndpoint(): URI? =
    runCatching { URI(requestEndpoint()) }.getOrNull()

private fun Provider.officialChannel(): ChatChannelPreset? {
    val endpoint = parsedEndpoint() ?: return null
    if (type != ProviderType.OpenAI || endpoint.scheme != "https" ||
        (endpoint.port != -1 && endpoint.port != 443) || endpoint.userInfo != null
    ) return null
    val host = endpoint.host?.lowercase() ?: return null
    return when {
        endpoint.rawPath == ProviderCatalogGenerated.dashScopeChatCompletionsPath &&
            (ProviderCatalogGenerated.isDashScopeHost(host) ||
                ProviderCatalogGenerated.isDashScopeWorkspaceHost(host)) -> ChatChannelPreset.DashScope
        ProviderCatalogGenerated.isArkHost(host) &&
            endpoint.rawPath == ProviderCatalogGenerated.arkChatCompletionsPath -> ChatChannelPreset.Ark
        else -> null
    }
}

fun Provider.availableVideoInputFormat(): VideoInputFormat? = when (type) {
    ProviderType.OpenAI -> VideoInputFormat.ChatVideoUrl.takeUnless {
        parsedEndpoint()?.host?.let(ProviderCatalogGenerated::isOpenAiVideoExcludedHost) == true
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
                ChatChannelPreset.DashScope -> ProviderCatalogGenerated.matchesVideoModel("dashscope", model.wireId)
                ChatChannelPreset.Ark -> ProviderCatalogGenerated.matchesVideoModel("ark", model.wireId)
                null -> (type == ProviderType.Google || type == ProviderType.GeminiInteractions) &&
                    requestEndpoint() == type.defaultBaseUrl + type.defaultPath &&
                    ProviderCatalogGenerated.matchesVideoModel("gemini", model.wireId)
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
