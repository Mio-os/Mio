package com.mine.minechat.core.repository

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.attachment.writeMediaBase64
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.MediaBase64PageBytes
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaOriginalMissing
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.network.media.MediaGatewayClient
import com.mine.minechat.core.network.media.MediaGatewayError
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class MediaImageLibrary(
    private val context: Context,
    private val messageParts: MessagePartDao,
    private val client: MediaGatewayClient,
    private val cloud: MediaCloudObjects,
    private val activeStorage: () -> String,
) {
    private val originals = MediaOriginalFiles(File(context.filesDir, AttachmentRepository.UploadDirName))
    private val fileRevision = MutableStateFlow(0L)
    private val linkRevision = MutableStateFlow(0L)
    private val links = MediaShareLinks(File(context.noBackupFilesDir, "media-links"))
    private val cloudMetadata = LruCache<String, MediaLease>(256)
    private val refreshLocks = Array(16) { Mutex() }

    fun images() = combine(messageParts.observeImageReferences().distinctUntilChanged(), fileRevision) { rows, _ ->
        originals.gallery(rows.map { MediaImageEntry(it.reference, it.firstSeen) })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun imageInfo(reference: String): MediaImageInfo = withContext(Dispatchers.IO) {
        val local = originals.local(reference)
        val remote = remoteReference(reference, local)
        val details = originals.describe(reference, local, messageParts.firstImageMessageTime(reference), remote != null)
        val lease = remote?.let(cloudMetadata::get)
        if (lease == null) details else details.copy(
            sha256 = details.sha256 ?: lease.hash, sizeBytes = details.sizeBytes ?: lease.size,
            mime = details.mime ?: lease.mime,
        )
    }

    fun imageLink(reference: String) = combine(linkRevision, fileRevision) { _, _ ->
        remoteReference(reference, originals.local(reference))?.let(links::find)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun storeGeneratedImage(image: ImageBytes, description: String, storeCloud: Boolean): File =
        withContext(Dispatchers.IO) {
            val file = originals.store(image)
            originals.recordGenerated(file, description.take(400))
            fileRevision.update { it + 1 }
            if (storeCloud) replicateGeneratedImage(file)
            file
        }

    private suspend fun replicateGeneratedImage(file: File) {
        try {
            val reference = uri(file)
            refreshLock(reference).withLock {
                if (remoteReference(reference, file) == null) uploadOriginal(reference, file, activeStorage())
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            MineLog.w("Media", "云端副本上传失败，本机原件已保存")
        }
    }

    suspend fun outboundImageUrl(reference: String): String = withContext(Dispatchers.IO) {
        val local = originals.local(reference)
        val remote = remoteReference(reference, local)
        if (remote != null) {
            try {
                return@withContext cloud.lease(remote, outbound = true, verify = true).link.url
            } catch (failure: MediaGatewayError) {
                if (failure.code != 404 || local == null) throw failure
            }
        }
        val file = local ?: saveLocal(reference)
        cloud.putOutbound(activeStorage(), file, requireNotNull(originals.describeFile(file).sha256)).url
    }

    suspend fun refreshImageLink(reference: String): MediaLink = withContext(Dispatchers.IO) {
        val key = remoteReference(reference, originals.local(reference)) ?: reference
        refreshLock(key).withLock {
            val local = originals.local(reference)
            val remote = remoteReference(reference, local)
            val target = if (remote == null) {
                val storage = activeStorage()
                check(storage.isNotBlank()) { "请先配置媒体存储" }
                uploadOriginal(reference, local ?: saveLocal(reference), storage)
            } else {
                try {
                    return@withLock share(remote)
                } catch (failure: MediaGatewayError) {
                    if (failure.code != 404) throw failure
                    if (local == null) throw MediaOriginalMissing()
                    uploadOriginal(reference, local, cloudIds(remote).first, repair = true)
                }
            }
            share(target)
        }
    }

    suspend fun previewUrl(reference: String): String = withContext(Dispatchers.IO) {
        val remote = remoteReference(reference, originals.local(reference)) ?: return@withContext reference
        cloud.lease(remote).also {
            cloudMetadata.put(remote, it)
            originals.recordCloudHash(remote, it.hash)
        }.link.url
    }

    suspend fun localCopy(reference: String): File? = withContext(Dispatchers.IO) {
        originals.local(reference)
    }

    suspend fun saveLocal(reference: String): File = withContext(Dispatchers.IO) {
        originals.local(reference)?.let { return@withContext it }
        val remote = remoteReference(reference, null)
        val lease = remote?.let { cloud.lease(it) }
        val file = originals.store(
            ImageBytes { output ->
                when {
                    lease != null -> client.read(lease.link.url) { it.copyTo(output) }
                    reference.startsWith("data:image/") -> decodeImageData(reference, output)
                    reference.startsWith("content://") -> {
                        val input = context.contentResolver.openInputStream(Uri.parse(reference))
                        requireNotNull(input) { "无法打开图片" }.use { it.copyTo(output) }
                    }
                    else -> client.read(reference, allowHttp = true) { it.copyTo(output) }
                }
            }, lease?.hash, lease?.size,
        )
        originals.associate(reference, remote, file)
        if (remote != null) originals.associate(uri(file), remote, file)
        fileRevision.update { it + 1 }
        file
    }

    suspend fun exportBase64(reference: String, destination: OutputStream) = withContext(Dispatchers.IO) {
        saveLocal(reference).inputStream().use { writeMediaBase64(it, destination) }
    }

    suspend fun restoreOriginal(reference: String, image: ImageBytes): File = withContext(Dispatchers.IO) {
        val remote = remoteReference(reference, null) ?: throw MediaOriginalMissing()
        val expected = originals.expectedHash(reference) ?: originals.expectedHash(remote) ?: throw MediaOriginalMissing()
        val file = originals.store(image, expectedHash = expected)
        originals.associate(reference, remote, file)
        originals.associate(uri(file), remote, file)
        fileRevision.update { it + 1 }
        file
    }

    suspend fun base64Page(reference: String, page: Int): String = withContext(Dispatchers.IO) {
        require(page >= 0)
        RandomAccessFile(saveLocal(reference), "r").use { file ->
            val start = page.toLong() * MediaBase64PageBytes
            if (start >= file.length()) return@use ""
            val bytes = ByteArray(minOf(MediaBase64PageBytes.toLong(), file.length() - start).toInt())
            file.seek(start)
            file.readFully(bytes)
            Base64.getEncoder().encodeToString(bytes)
        }
    }

    private fun decodeImageData(reference: String, output: OutputStream) {
        require(reference.substringBefore(',').endsWith(";base64"))
        val encoded = reference.substringAfter(',', "")
        require(encoded.length.toLong() <= ((MediaGatewayClient.MaxImageBytes + 2L) / 3 * 4))
        Base64.getDecoder().wrap(encoded.byteInputStream(Charsets.US_ASCII)).use { it.copyTo(output) }
    }

    private fun refreshLock(reference: String): Mutex =
        refreshLocks[(reference.hashCode() and Int.MAX_VALUE) % refreshLocks.size]

    private fun uploadOriginal(reference: String, file: File, storage: String, repair: Boolean = false): String {
        val hash = requireNotNull(originals.describeFile(file).sha256)
        val remote = cloud.putOriginal(storage, file, hash, repair)
        originals.associate(reference, remote, file)
        originals.associate(uri(file), remote, file)
        originals.associate(remote, remote, file)
        fileRevision.update { it + 1 }
        return remote
    }

    private fun share(remote: String): MediaLink {
        val lease = cloud.lease(remote, verify = true)
        cloudMetadata.put(remote, lease)
        originals.recordCloudHash(remote, lease.hash)
        links.store(remote, lease.link)
        linkRevision.update { it + 1 }
        return lease.link
    }

    private fun remoteReference(reference: String, local: File?): String? =
        originals.remote(reference) ?: local?.let { originals.remote(uri(it)) }
}
