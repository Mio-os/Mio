package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ChatChannelPreset
import com.mine.minechat.core.model.ProviderType

internal enum class ProviderTemplate(
    val type: ProviderType,
    val subtitle: Int,
    val iconName: String,
    val channel: ChatChannelPreset? = null,
) {
    DashScope(ProviderType.OpenAI, R.string.provider_template_bailian, "bailian", ChatChannelPreset.DashScope),
    Ark(ProviderType.OpenAI, R.string.provider_template_ark, "doubao", ChatChannelPreset.Ark),
    OpenAiChat(ProviderType.OpenAI, R.string.provider_format_subtitle_openai, "openai"),
    OpenAiResponses(ProviderType.OpenAIResponses, R.string.provider_format_subtitle_responses, "openai"),
    Gemini(ProviderType.Google, R.string.provider_format_subtitle_gemini, "gemini"),
    Claude(ProviderType.Claude, R.string.provider_format_subtitle_claude, "anthropic");

    val defaultName: String get() = channel?.title.orEmpty()
    val baseUrl: String get() = channel?.baseUrl ?: type.defaultBaseUrl
}
