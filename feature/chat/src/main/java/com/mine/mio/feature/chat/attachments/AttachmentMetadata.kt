package com.mine.mio.feature.chat.attachments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.LruMap
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AttachmentMetadata(val sizeBytes: Long)

private val metadataCache = LruMap<String, AttachmentMetadata>(128)

// 选取入口在 IO 线程预读文档字节数。
internal fun warmAttachmentMetadata(part: ChatMessagePart) {
    if (part is ChatMessagePart.Document) readAttachmentMetadata(part.url)
}

@Composable
internal fun rememberAttachmentMetadata(url: String): AttachmentMetadata? {
    var metadata by remember(url) { mutableStateOf(cachedMetadata(url)) }
    LaunchedEffect(url) {
        if (metadata == null) {
            metadata = withContext(Dispatchers.IO) { readAttachmentMetadata(url) }
        }
    }
    return metadata
}

private fun cachedMetadata(url: String): AttachmentMetadata? =
    synchronized(metadataCache) { metadataCache[url] }

private fun readAttachmentMetadata(url: String): AttachmentMetadata? {
    cachedMetadata(url)?.let { return it }
    val path = AttachmentPaths.localPathOf(url) ?: url.takeIf { it.startsWith("/") } ?: return null
    val file = File(path)
    if (!file.isFile) return null
    val metadata = AttachmentMetadata(file.length())
    synchronized(metadataCache) { metadataCache[url] = metadata }
    return metadata
}
