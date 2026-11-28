package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.writeMediaBase64
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaOriginalMissing
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.network.media.MediaGatewayClient
import com.mine.mio.core.network.media.MediaGatewayError
import com.mine.mio.core.repository.util.ImageBoundsDecoder
import com.mine.mio.core.repository.util.MediaContentReader
import com.mine.mio.core.repository.util.NoOpImageBoundsDecoder
import com.mine.mio.core.repository.util.NoOpMediaContentReader
import com.mine.mio.core.repository.util.SynchronizedLruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.Base64

internal class MediaImageLibrary(
    filesDir: File,
    noBackupDir: File,
    private val messageParts: MessagePartDao,
    private val client: MediaGatewayClient,
    private val cloud: MediaCloudObjects,
    private val hasStorageCredentials: (String) -> Boolean = { true },
    private val contentReader: MediaContentReader = NoOpMediaContentReader,
    boundsDecoder: ImageBoundsDecoder = NoOpImageBoundsDecoder,
    private val activeStorage: () -> String,
) {
    private val originals = MediaOriginalFiles(File(filesDir, AttachmentRepository.UploadDirName), boundsDecoder)
    private val ownership = MediaImageOwnership(filesDir, originals, messageParts)
    private val fileRevision = MutableStateFlow(0L)
    private val linkRevision = MutableStateFlow(0L)
    private val links = MediaShareLinks(File(noBackupDir, "media-links"))
    private val cloudMetadata = SynchronizedLruCache<String, MediaLease>(256)
    private val refreshLocks = Array(16) { Mutex() }
    private val outboundLinks = MediaOutboundLinks(client::objectAvailable)

    fun images() = fileRevision.map {
        ownership.retainExisting()
        ownership.entries()
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun savedImageSizes(references: Set<String>): Map<String, MediaImageSize> = withContext(Dispatchers.IO) {
        buildMap {
            for (reference in references) {
                val isAbsPath = reference.startsWith('/') ||
                    (reference.length >= 3 && reference[1] == ':' && (reference[2] == '\\' || reference[2] == '/'))
                val lookup = if (isAbsPath) uri(File(reference)) else reference
                val size = ownership.find(lookup)?.takeUnless { it.deleted }?.size ?: continue
                put(reference, size)
            }
        }
    }

    fun observeDeleted(reference: String) = fileRevision.map { deleted(reference) }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun isDeleted(reference: String) = withContext(Dispatchers.IO) { deleted(reference) }

    suspend fun retainExisting() = withContext(Dispatchers.IO) { ownership.retainExisting() }

    suspend fun ownsLocalImage(file: File) = withContext(Dispatchers.IO) { ownership.owns(file) }
    fun observeImageStorage() = ownership.observeStorage(fileRevision)

    suspend fun register(reference: String): String = withContext(Dispatchers.IO) {
        ownership.register(reference).also { if (it != reference) fileRevision.update { revision -> revision + 1 } }
    }

    suspend fun importImage(image: ImageBytes, name: String): String = withContext(Dispatchers.IO) {
        ownership.import(image, name).reference.also { fileRevision.update { revision -> revision + 1 } }
    }

    suspend fun deleteImages(references: Set<String>): Int = withContext(Dispatchers.IO) {
        ownership.retainExisting()
        try { ownership.delete(references) } finally { fileRevision.update { it + 1 } }
    }

    suspend fun unreferenced(references: Set<String>) = withContext(Dispatchers.IO) { ownership.unreferenced(references) }

    suspend fun countSessions(references: Set<String>): Int = withContext(Dispatchers.IO) {
        ownership.countSessions(references)
    }

    private fun deleted(reference: String): Boolean = ownership.find(reference)?.deleted == true

    private fun local(reference: String): File? {
        val record = ownership.find(reference)
        if (record?.deleted == true) return null
        return record?.let(ownership::file) ?: originals.local(ownership.source(reference))
    }

    suspend fun imageInfo(reference: String): MediaImageInfo = withContext(Dispatchers.IO) {
        if (deleted(reference)) return@withContext ownership.describe(reference, null, false)
        val local = local(reference)
        val remote = remoteReference(reference, local)
        val details = ownership.describe(reference, local, remote != null)
        val lease = remote?.let(cloudMetadata::get)
        val info = if (lease == null) details else details.copy(
            sha256 = details.sha256 ?: lease.hash, sizeBytes = details.sizeBytes ?: lease.size,
            mime = details.mime ?: lease.mime,
        )
        ownership.applyDisplayName(reference, info)
    }

    fun imageLink(reference: String) = combine(linkRevision, fileRevision) { _, _ ->
        if (deleted(reference)) null else remoteReference(reference, local(reference))?.let(links::find)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun storeGeneratedImage(image: ImageBytes, description: String, storeCloud: Boolean,
        source: com.mine.mio.core.model.generation.ImageCreationSource? = null): StoredMediaImage =
        withContext(Dispatchers.IO) {
            val asset = if (source == null) ownership.import(image, name = null) else ownership.publish(image, source)
            val file = requireNotNull(ownership.file(asset))
            originals.recordGenerated(file, description.take(400))
            fileRevision.update { it + 1 }
            if (storeCloud) replicateGeneratedImage(asset.reference, file)
            StoredMediaImage(asset.reference, file)
        }

    private suspend fun replicateGeneratedImage(reference: String, file: File) {
        try {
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
        if (deleted(reference)) throw MediaImageDeleted()
        val local = local(reference)
        val remote = remoteReference(reference, local)
        if (remote != null && hasStorageCredentials(cloudIds(remote).first)) {
            return@withContext outboundLinks.resolve(remote) { missing ->
                fun repair(): MediaLink {
                    val file = local ?: throw MediaOriginalMissing()
                    val restored = uploadOriginal(reference, file, cloudIds(remote).first, repair = true)
                    return cloud.lease(restored, outbound = true, verify = true).link
                }
                if (missing) repair() else repairMissing(
                    { cloud.lease(remote, outbound = true, verify = true).link }, ::repair,
                )
            }.url
        }
        val source = ownership.source(reference)
        if (source.isPublicImageUrl()) return@withContext source
        val storage = activeStorage().takeIf { it.isNotBlank() && hasStorageCredentials(it) }
            ?: throw MediaRelayNotConfigured()
        val file = local ?: saveLocal(reference)
        val hash = requireNotNull(originals.describeFile(file).sha256)
        outboundLinks.resolve("$storage/$hash") { cloud.putOutbound(storage, file, hash, repair = it) }.url
    }

    suspend fun refreshImageLink(reference: String): MediaLink = withContext(Dispatchers.IO) {
        if (deleted(reference)) throw MediaImageDeleted()
        val key = remoteReference(reference, local(reference)) ?: reference
        refreshLock(key).withLock {
            if (deleted(reference)) throw MediaImageDeleted()
            val local = local(reference)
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
        if (deleted(reference)) throw MediaImageDeleted()
        val remote = remoteReference(reference, local(reference)) ?: return@withContext ownership.source(reference)
        cloud.lease(remote).also {
            cloudMetadata.put(remote, it)
            originals.recordCloudHash(remote, it.hash)
        }.link.url
    }

    suspend fun localCopy(reference: String): File? = withContext(Dispatchers.IO) {
        local(reference)
    }

    suspend fun saveLocal(reference: String): File = withContext(Dispatchers.IO) {
        if (deleted(reference)) throw MediaImageDeleted()
        local(reference)?.let { return@withContext it }
        val source = ownership.source(reference)
        if (source.startsWith(LibraryImageReferencePrefix) || source.startsWith("file://")) throw MediaOriginalMissing()
        val remote = remoteReference(reference, null)
        val lease = remote?.let { cloud.lease(it) }
        val file = originals.store(
            ImageBytes { output ->
                when {
                    lease != null -> client.read(lease.link.url) { it.copyTo(output) }
                    source.startsWith("data:image/") -> decodeImageData(source, output)
                    source.startsWith("content://") -> {
                        val input = contentReader.open(source)
                        requireNotNull(input) { "无法打开图片" }.use { it.copyTo(output) }
                    }
                    else -> client.read(source, allowHttp = true) { it.copyTo(output) }
                }
            }, lease?.hash, lease?.size,
        )
        ownership.attachDownloaded(reference, file)
        originals.associate(reference, remote, file)
        if (remote != null) originals.associate(uri(file), remote, file)
        fileRevision.update { it + 1 }
        file
    }

    suspend fun exportBase64(reference: String, destination: OutputStream) = withContext(Dispatchers.IO) {
        saveLocal(reference).inputStream().use { writeMediaBase64(it, destination) }
    }

    suspend fun restoreOriginal(reference: String, image: ImageBytes): File = withContext(Dispatchers.IO) {
        if (deleted(reference)) throw MediaImageDeleted()
        val remote = remoteReference(reference, null) ?: throw MediaOriginalMissing()
        val expected = originals.expectedHash(reference) ?: originals.expectedHash(remote) ?: throw MediaOriginalMissing()
        val file = originals.store(image, expectedHash = expected)
        ownership.attachDownloaded(reference, file)
        originals.associate(reference, remote, file)
        originals.associate(uri(file), remote, file)
        fileRevision.update { it + 1 }
        file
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
        originals.remote(reference) ?: originals.remote(ownership.source(reference))
            ?: local?.let { originals.remote(uri(it)) }
}

private fun String.isPublicImageUrl(): Boolean = startsWith("https://") &&
    runCatching { java.net.URI(this).let { it.host != null && it.userInfo == null && it.fragment == null } }
        .getOrDefault(false)
