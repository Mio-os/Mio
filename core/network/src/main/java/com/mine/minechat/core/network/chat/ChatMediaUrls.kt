package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.requestEndpoint

internal data class PreparedChatMedia(val request: ChatStreamRequest, val signed: Boolean = false)

internal suspend fun ChatStreamRequest.prepareMediaUrls(media: MediaRepository?): PreparedChatMedia {
    val settings = media?.settings?.value ?: return PreparedChatMedia(this)
    if (provider.type != ProviderType.OpenAI && provider.type != ProviderType.OpenAIResponses) {
        return PreparedChatMedia(this)
    }
    if (settings.outboundEndpoint != provider.requestEndpoint().removeSuffix("/") ||
        settings.outboundModel != modelId) return PreparedChatMedia(this)
    val prepared = mutableMapOf<String, String>()
    val messages = messages.map { message ->
        if (message.role != "user") message else message.copy(images = message.images.map { image ->
            val url = prepared[image.url] ?: media.outboundImageUrl(image.url).also { prepared[image.url] = it }
            PromptImage(url)
        })
    }
    return PreparedChatMedia(copy(messages = messages), prepared.isNotEmpty())
}

internal fun imageUrls(message: PromptMessage): List<String> = message.images.mapNotNull { image ->
    if (image.url.startsWith("https://")) image.url
    else ImageEncoder.encode(image.url)?.let { "data:${it.mime};base64,${it.base64}" }
}
