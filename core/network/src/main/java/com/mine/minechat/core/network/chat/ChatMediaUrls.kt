package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.supportsRelayedImages
import java.net.URI

internal data class PreparedChatMedia(val request: ChatStreamRequest, val signed: Boolean = false)

internal suspend fun ChatStreamRequest.prepareMediaUrls(media: MediaRepository?): PreparedChatMedia {
    if (media == null || messages.none { it.role == "user" && it.images.isNotEmpty() }) return PreparedChatMedia(this)
    val useUrl = provider.supportsRelayedImages() && media.usesImageUrls(provider, modelKey, modelId)
    val prepared = mutableMapOf<String, String>()
    var signed = false
    val messages = messages.map { message ->
        if (message.role != "user") message else message.copy(images = message.images.map { image ->
            val source = image.url
            val url = prepared.getOrPut(source) {
                when {
                    useUrl && source.isValidHttpsImageUrl() -> source.also { signed = true }
                    useUrl -> media.outboundImageUrl(source).also { signed = true }
                    source.startsWith(MediaReferencePrefix) || source.isValidHttpsImageUrl() || source.startsWith("http://") ||
                        source.startsWith("data:image/") || source.startsWith("content://") ->
                        "file://${media.saveLocal(source).toURI().rawPath}"
                    else -> source
                }
            }
            PromptImage(url)
        })
    }
    return PreparedChatMedia(copy(messages = messages), signed)
}

private fun String.isValidHttpsImageUrl(): Boolean = startsWith("https://") &&
    runCatching { URI(this).let { it.host != null && it.userInfo == null && it.fragment == null } }.getOrDefault(false)

internal fun imageUrls(message: PromptMessage): List<String> = message.images.mapNotNull { image ->
    if (image.url.startsWith("https://")) image.url
    else ImageEncoder.encode(image.url)?.let { "data:${it.mime};base64,${it.base64}" }
}
