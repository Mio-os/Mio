package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ChatChannelPreset
import com.mine.minechat.core.model.ProviderType

internal enum class ProviderTemplate(
    val type: ProviderType,
    val iconName: String,
    val channel: ChatChannelPreset? = null,
    private val nameOverride: String? = null,
) {
    DashScope(ProviderType.OpenAI, "alibabacloud", ChatChannelPreset.DashScope),
    Ark(ProviderType.OpenAI, "doubao", ChatChannelPreset.Ark),
    OpenAiChat(ProviderType.OpenAI, "openai", nameOverride = "OpenAI"),
    OpenAiResponses(ProviderType.OpenAIResponses, "openai", nameOverride = "OpenAI"),
    Gemini(ProviderType.Google, "gemini", nameOverride = "Gemini"),
    Claude(ProviderType.Claude, "anthropic", nameOverride = "Anthropic");

    val defaultName: String get() = channel?.title ?: requireNotNull(nameOverride)
    val baseUrl: String get() = channel?.baseUrl ?: type.defaultBaseUrl
}
