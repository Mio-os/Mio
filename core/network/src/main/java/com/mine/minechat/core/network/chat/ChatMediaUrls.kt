package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.LibraryImageReferencePrefix
import com.mine.minechat.core.domain.repository.MediaImageDeleted
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRelayNotConfigured
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.supportsRelayedImages
import java.net.URI

internal data class PreparedChatMedia(val request: ChatStreamRequest, val signed: Boolean = false)

internal suspend fun ChatStreamRequest.prepareMediaUrls(media: MediaRepository?): PreparedChatMedia {
    if (media == null || messages.none { it.role == "user" && it.images.isNotEmpty() }) return PreparedChatMedia(this)
    val useUrl = provider.supportsRelayedImages() && media.usesImageUrls(provider, modelKey, modelId)
    val prepared = mutableMapOf<String, String?>()
    val lastUser = messages.indexOfLast { it.role == "user" }
    var signed = false
    val messages = messages.mapIndexed { index, message ->
        if (message.role != "user") return@mapIndexed message
        val images = message.images.mapNotNull { image ->
            val source = image.url
            if (!prepared.containsKey(source)) {
                prepared[source] = if (media.isImageDeleted(source)) null else
                    media.prepareImage(source, useUrl)
            }
            val url = prepared[source]
            if (url == null && index == lastUser) throw MediaImageDeleted()
            if (url?.startsWith("https://") == true) signed = true
            url?.let(::PromptImage)
        }
        val texts = if (message.images.isNotEmpty() && images.isEmpty() &&
            message.texts.isEmpty() && message.videos.isEmpty()
        ) listOf("图片已删除") else message.texts
        message.copy(texts = texts, images = images)
    }
    return PreparedChatMedia(copy(messages = messages), signed)
}

private suspend fun MediaRepository.prepareImage(source: String, useUrl: Boolean): String {
    if (useUrl) {
        if (source.isValidHttpsImageUrl()) return source
        try {
            return outboundImageUrl(source)
        } catch (_: MediaRelayNotConfigured) {
            // No relay is installed. Keep the configured preference for the next request.
            return localImageUrl(source)
        }
    }
    return when {
        source.startsWith(LibraryImageReferencePrefix) || source.startsWith(MediaReferencePrefix) ||
            source.startsWith("http://") || source.startsWith("https://") ||
            source.startsWith("data:image/") || source.startsWith("content://") ||
            "/${AttachmentRepository.ImageDraftDirName}/" in source ->
            localImageUrl(source)
        else -> source
    }
}

private suspend fun MediaRepository.localImageUrl(source: String): String =
    "file://${saveLocal(source).toURI().rawPath}"

private fun String.isValidHttpsImageUrl(): Boolean = startsWith("https://") &&
    runCatching { URI(this).let { it.host != null && it.userInfo == null && it.fragment == null } }.getOrDefault(false)

internal fun imageUrls(message: PromptMessage): List<String> = message.images.mapNotNull { image ->
    if (image.url.startsWith("https://")) image.url
    else ImageEncoder.encode(image.url)?.let { "data:${it.mime};base64,${it.base64}" }
}
