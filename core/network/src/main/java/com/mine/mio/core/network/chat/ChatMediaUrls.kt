package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.supportsRelayedImages
import java.net.URI

internal data class PreparedChatMedia(val request: ChatStreamRequest, val signed: Boolean = false)

private sealed interface NormalizedMediaSource {
    data class Valid(val source: String) : NormalizedMediaSource
    data object Invalid : NormalizedMediaSource
}

internal suspend fun ChatStreamRequest.prepareMediaUrls(media: MediaRepository?): PreparedChatMedia {
    if (media == null || messages.none { it.role == "user" && it.images.isNotEmpty() }) return PreparedChatMedia(this)
    val useUrl = provider.supportsRelayedImages() && media.usesImageUrls(provider, modelKey, modelId)
    val prepared = mutableMapOf<String, String?>()
    val lastUser = messages.indexOfLast { it.role == "user" }
    var signed = false
    val messages = messages.mapIndexed { index, message ->
        if (message.role != "user") return@mapIndexed message
        val images = message.images.mapNotNull { image ->
            val normalized = normalizeInternalMediaSource(image.url)
            if (normalized is NormalizedMediaSource.Invalid) {
                MineLog.w("ChatMedia", "拒绝非法内部媒体引用，发往模型前已跳过: ${mediaLogPreview(image.url)}")
                return@mapNotNull null
            }
            val source = (normalized as NormalizedMediaSource.Valid).source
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

private fun normalizeInternalMediaSource(raw: String): NormalizedMediaSource {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return NormalizedMediaSource.Valid(raw)
    if (trimmed.startsWith(LibraryImageReferencePrefix)) {
        val id = trimmed.removePrefix(LibraryImageReferencePrefix)
        return if (isSafeSingleSegmentMediaKey(id)) NormalizedMediaSource.Valid(trimmed) else NormalizedMediaSource.Invalid
    }
    if (trimmed.startsWith(MediaReferencePrefix)) {
        val rest = trimmed.removePrefix(MediaReferencePrefix)
        return if (isSafeMultiSegmentMediaKey(rest)) NormalizedMediaSource.Valid(trimmed) else NormalizedMediaSource.Invalid
    }
    val noFrag = trimmed.substringBefore('#')
    val qIdx = noFrag.indexOf('?')
    val path = if (qIdx >= 0) noFrag.substring(0, qIdx) else noFrag
    if (path == "/api/v1/media/content" || path == "/media/content") {
        if (qIdx < 0) return NormalizedMediaSource.Invalid
        val query = noFrag.substring(qIdx + 1)
        val encodedRef = query.split('&')
            .firstOrNull { it.startsWith("ref=") }
            ?.substringAfter('=')
            ?: return NormalizedMediaSource.Invalid
        val decoded = decodePercentStrict(encodedRef)?.trim() ?: return NormalizedMediaSource.Invalid
        return when {
            decoded.startsWith(LibraryImageReferencePrefix) -> {
                val id = decoded.removePrefix(LibraryImageReferencePrefix)
                if (isSafeSingleSegmentMediaKey(id)) NormalizedMediaSource.Valid(decoded) else NormalizedMediaSource.Invalid
            }
            decoded.startsWith(MediaReferencePrefix) -> {
                val rest = decoded.removePrefix(MediaReferencePrefix)
                if (isSafeMultiSegmentMediaKey(rest)) NormalizedMediaSource.Valid(decoded) else NormalizedMediaSource.Invalid
            }
            else -> NormalizedMediaSource.Invalid
        }
    }
    return NormalizedMediaSource.Valid(raw)
}

private fun isSafeSingleSegmentMediaKey(key: String): Boolean =
    key.isNotEmpty() &&
        key != "." &&
        '/' !in key &&
        '\\' !in key &&
        ".." !in key &&
        '\u0000' !in key &&
        ':' !in key &&
        '%' !in key &&
        key.none { it.isISOControl() }

private fun isSafeMultiSegmentMediaKey(rest: String): Boolean {
    if (rest.isEmpty() || '\\' in rest || ".." in rest || '\u0000' in rest || ':' in rest || '%' in rest) return false
    if (rest.none { it.isISOControl() }.not()) return false
    val segs = rest.split('/')
    return segs.isNotEmpty() && segs.all { it.isNotEmpty() && it != "." && it != ".." }
}

private fun decodePercentStrict(raw: String): String? {
    val out = java.io.ByteArrayOutputStream(raw.length)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        if (ch == '%') {
            if (i + 2 >= raw.length) return null
            val hi = Character.digit(raw[i + 1], 16)
            val lo = Character.digit(raw[i + 2], 16)
            if (hi < 0 || lo < 0) return null
            out.write((hi shl 4) or lo)
            i += 3
        } else {
            out.write(ch.toString().toByteArray(Charsets.UTF_8))
            i += 1
        }
    }
    return out.toString(Charsets.UTF_8.name())
}

internal fun mediaLogPreview(raw: String): String {
    val trimmed = raw.trim()
    val b64Idx = trimmed.indexOf(";base64,")
    if (b64Idx >= 0) return trimmed.take((b64Idx + ";base64,".length).coerceAtMost(80)) + "<redacted>"
    return if (trimmed.length > 120) trimmed.take(120) + "..." else trimmed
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
        ?: run {
            MineLog.w("ChatMedia", "无法编码图片附件，发往模型前已跳过: ${mediaLogPreview(image.url)}")
            null
        }
}
