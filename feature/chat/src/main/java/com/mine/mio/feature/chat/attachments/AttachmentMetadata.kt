package com.mine.mio.feature.chat.attachments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.feature.chat.LruMap
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

internal data class AttachmentMetadata(
    val sizeBytes: Long,
    val name: String = "",
    val isText: Boolean = false,
    val mimeType: String = "application/octet-stream",
)

private val metadataCache = LruMap<String, AttachmentMetadata>(128)

private fun cacheKey(nodeId: String, url: String): String = "$nodeId::$url"

internal fun cachedAttachmentMetadata(nodeId: String, url: String): AttachmentMetadata? =
    synchronized(metadataCache) { metadataCache[cacheKey(nodeId, url)] }

internal fun cacheAttachmentMetadata(nodeId: String, url: String, stat: NodeFileStat): AttachmentMetadata {
    val meta = AttachmentMetadata(
        sizeBytes = stat.sizeBytes,
        name = stat.name,
        isText = stat.isText,
        mimeType = stat.mimeType,
    )
    synchronized(metadataCache) { metadataCache[cacheKey(nodeId, url)] = meta }
    return meta
}

// 本地选取入口在 IO 线程预填元数据（仅针对刚落本机暂存的文件；远端展示一律走 NodeFileRepository.stat）。
internal fun warmAttachmentMetadata(part: ChatMessagePart) {
    if (part !is ChatMessagePart.Document) return
    val path = AttachmentPaths.localPathOf(part.url) ?: part.url.takeIf { it.startsWith("/") } ?: return
    val file = File(path)
    if (!file.isFile) return
    val meta = AttachmentMetadata(sizeBytes = file.length(), name = file.name)
    val nodeId = GlobalContext.getOrNull()?.getOrNull<NodeFileRepository>()?.scopeNodeId ?: "local"
    synchronized(metadataCache) { metadataCache[cacheKey(nodeId, part.url)] = meta }
}

@Composable
internal fun rememberAttachmentMetadata(url: String): AttachmentMetadata? {
    val repo = remember { GlobalContext.getOrNull()?.getOrNull<NodeFileRepository>() }
    val nodeId = repo?.scopeNodeId ?: "local"
    var metadata by remember(nodeId, url) { mutableStateOf(cachedAttachmentMetadata(nodeId, url)) }
    LaunchedEffect(nodeId, url) {
        if (metadata == null && repo != null) {
            metadata = withContext(Dispatchers.IO) {
                runCatching { repo.stat(url) }.getOrNull()?.let { cacheAttachmentMetadata(nodeId, url, it) }
            }
        }
    }
    return metadata
}
