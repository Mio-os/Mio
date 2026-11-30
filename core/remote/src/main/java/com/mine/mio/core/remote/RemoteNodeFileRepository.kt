package com.mine.mio.core.remote

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 远端节点文件仓库实现：
// - stat/readText 走 /api/v1/files/{stat,text}；
// - openLocalCopy 走 /api/v1/files/raw 流式落盘到节点隔离缓存目录，并带 ETag 304 复用。
internal class RemoteNodeFileRepository(
    override val scopeNodeId: String,
    private val client: RemoteHttpClient,
    private val cacheDir: File,
) : NodeFileRepository {

    override suspend fun stat(path: String): NodeFileStat? =
        client.getOrNull("/files/stat?path=${enc(path)}")

    override suspend fun readText(path: String, maxBytes: Int): NodeFileText? =
        client.getOrNull("/files/text?path=${enc(path)}&maxBytes=$maxBytes")

    override suspend fun openLocalCopy(path: String): File? = withContext(Dispatchers.IO) {
        val target = cacheTargetFor(path)
        val etagFile = File(target.parentFile, target.name + ".etag")
        val existingEtag = if (target.isFile) runCatching { etagFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } else null
        when (val res = client.downloadToFile("/files/raw?path=${enc(path)}", target, ifNoneMatch = existingEtag)) {
            RemoteFileDownloadResult.NotFound -> null
            RemoteFileDownloadResult.NotModified -> target.takeIf { it.isFile }
            is RemoteFileDownloadResult.Downloaded -> {
                if (!res.etag.isNullOrBlank()) {
                    runCatching { etagFile.writeText(res.etag) }
                }
                target.takeIf { it.isFile }
            }
        }
    }

    private fun cacheTargetFor(path: String): File {
        val rawName = (AttachmentPaths.localPathOf(path) ?: path)
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .takeLast(80)
            .ifBlank { "file" }
        val hash = sha256Hex16(path)
        val dir = File(cacheDir, hash).apply { mkdirs() }
        return File(dir, rawName)
    }

    private fun sha256Hex16(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

class SwitchableNodeFileRepository(private val router: BackendRouter) : NodeFileRepository {
    override val scopeNodeId: String
        get() = router.current.nodeFiles.scopeNodeId

    override suspend fun stat(path: String): NodeFileStat? =
        router.current.nodeFiles.stat(path)

    override suspend fun readText(path: String, maxBytes: Int): NodeFileText? =
        router.current.nodeFiles.readText(path, maxBytes)

    override suspend fun openLocalCopy(path: String): File? =
        router.current.nodeFiles.openLocalCopy(path)
}
