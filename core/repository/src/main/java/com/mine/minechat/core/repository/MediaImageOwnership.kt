package com.mine.minechat.core.repository

import android.content.Context
import android.webkit.MimeTypeMap
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.GalleryImageStorage
import com.mine.minechat.core.domain.repository.LibraryImageReferencePrefix
import com.mine.minechat.core.domain.repository.MediaImageDeleted
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaOriginalMissing
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MediaImageOwnership(
    context: Context,
    private val originals: MediaOriginalFiles,
    private val parts: MessagePartDao,
) {
    private val upload = File(context.filesDir, AttachmentRepository.UploadDirName)
    private val catalog = MediaImageCatalog(upload)
    private val writes = Mutex()
    private var migrated = false

    fun find(reference: String): CatalogImage? = catalog.find(reference)
    fun file(image: CatalogImage): File? = if (image.deleted) null else catalog.file(image)?.takeIf(File::isFile)

    fun source(reference: String): String {
        val image = find(reference) ?: return reference
        if (image.deleted) throw MediaImageDeleted()
        return image.aliases.firstOrNull { it.startsWith(MediaReferencePrefix) }
            ?: image.aliases.firstOrNull {
                it.startsWith("https://") || it.startsWith("http://") || it.startsWith("content://") ||
                    it.startsWith("file://")
            }
            ?: file(image)?.let(::uri) ?: reference
    }

    suspend fun retainExisting() = writes.withLock {
        if (migrated) return@withLock
        val entries = parts.observeImageReferences().first().map { MediaImageEntry(it.reference, it.firstSeen) }
        // Register all message aliases before scanning the loose files, so cloud mappings survive session removal.
        entries.forEach { adopt(it) }
        originals.gallery(emptyList()).forEach { adopt(it) }
        for (image in catalog.all()) {
            if (image.size != null) continue
            val size = file(image)?.let(originals::readSize) ?: continue
            catalog.put(image.copy(size = size))
        }
        migrated = true
    }

    private fun activeImages(): List<CatalogImage> = catalog.all().filterNot { it.deleted }

    fun entries(): List<MediaImageEntry> = activeImages().asSequence()
        .map { MediaImageEntry(it.reference, it.time, it.size, it.creation) }
        .sortedByDescending { it.time ?: Long.MIN_VALUE }
        .toList()

    fun observeStorage(revisions: Flow<Long>): Flow<GalleryImageStorage> = revisions.map {
        retainExisting()
        writes.withLock {
            val images = activeImages()
            val bytes = images.asSequence().mapNotNull(::file).distinct().sumOf(File::length)
            GalleryImageStorage(images.size, bytes)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun publish(image: ImageBytes, source: com.mine.minechat.core.model.generation.ImageCreationSource): CatalogImage = writes.withLock {
        source.operationId?.let { operation ->
            catalog.all().firstOrNull { it.creation?.operationId == operation }?.let { return@withLock it }
        }
        lateinit var size: MediaImageSize
        val file = originals.store(image, limitForRelay = false) { stage ->
            size = originals.readSize(stage) ?: error("无法识别图片格式")
        }
        catalog.put(CatalogImage(path = requireNotNull(catalog.relative(file)), time = System.currentTimeMillis(),
            size = size, useImageIdForTitle = true, creation = source.copy(prompt = source.prompt.take(400))))
    }

    suspend fun import(image: ImageBytes, name: String?): CatalogImage = writes.withLock {
        registerFile(originals.store(image, limitForRelay = false), name = name, useImageIdForTitle = true)
    }

    suspend fun register(reference: String): String = writes.withLock {
        catalog.find(reference)?.let { return@withLock it.reference }
        if (reference.startsWith(LibraryImageReferencePrefix)) throw MediaOriginalMissing()
        val local = originals.local(reference)
        if (local != null && local.parentFile?.name == AttachmentRepository.ImageDraftDirName &&
            local.parentFile?.parentFile == upload
        ) {
            val file = originals.store(ImageBytes { output -> local.inputStream().use { it.copyTo(output) } },
                limitForRelay = false)
            val originalName = local.name.takeUnless { it.startsWith("camera_") }?.substringAfter('_')
            val entry = registerFile(file, aliases = setOf(catalog.alias(reference)), name = originalName,
                useImageIdForTitle = true)
            local.delete()
            return@withLock entry.reference
        }
        adopt(MediaImageEntry(reference), useImageIdForTitle = true)?.reference ?: reference
    }

    suspend fun delete(references: Set<String>): Int = writes.withLock {
        val images = references.mapNotNull(catalog::find).distinctBy { it.id }
        var removed = 0
        for (image in images) {
            if (!image.deleted) {
                catalog.put(image.copy(deleted = true))
                removed++
            }
            val file = catalog.file(image) ?: continue
            if (!catalog.hasLiveOwner(requireNotNull(image.path)) &&
                file.exists() && !file.delete()
            ) error("图片已从图库移除，但本机文件未能清理")
        }
        removed
    }

    fun owns(file: File): Boolean = catalog.owner(file) != null

    suspend fun attachDownloaded(reference: String, file: File) = writes.withLock {
        val image = catalog.find(reference) ?: return@withLock
        val path = requireNotNull(catalog.relative(file))
        if (image.deleted) {
            if (!catalog.hasLiveOwner(path)) file.delete()
            throw MediaImageDeleted()
        }
        catalog.put(image.copy(path = path, size = originals.readSize(file) ?: image.size))
    }

    suspend fun describe(reference: String, local: File?, remote: Boolean): MediaImageInfo {
        val image = catalog.find(reference)
        if (image?.deleted == true) return MediaImageInfo(
            title = image.name ?: "图片已删除", localFile = null, time = image.time, deleted = true,
            width = image.size?.width, height = image.size?.height,
        )
        val info = originals.describe(
            source(reference), local, image?.time ?: parts.firstImageMessageTime(reference), remote, image?.size,
        )
        val size = info.size
        if (image != null && image.size == null && size != null) writes.withLock {
            val latest = catalog.find(reference)
            if (latest != null && !latest.deleted && latest.size == null && latest.path == image.path) {
                catalog.put(latest.copy(size = size))
            }
        }
        image?.creation?.let { return info.copy(description = it.prompt) }
        return if (image?.name == null || image.useImageIdForTitle) info else info.copy(title = image.name)
    }

    fun applyDisplayName(reference: String, info: MediaImageInfo): MediaImageInfo {
        val image = catalog.find(reference)?.takeIf { it.useImageIdForTitle } ?: return info
        val extension = when (val mime = info.mime) {
            "image/jpeg" -> "jpg"
            else -> mime?.takeIf { it.startsWith("image/") }
                ?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)
        } ?: image.path?.takeIf { it.startsWith("media/") }
            ?.substringAfterLast('.', "")?.takeIf(String::isNotEmpty)
        val stem = "image_${image.id.replace("-", "").take(12)}"
        val title = extension?.let { "$stem.$it" } ?: stem
        return info.copy(title = title, originalFileName = image.name)
    }

    suspend fun unreferenced(references: Set<String>): Set<String> {
        val inUse = parts.loadImageSessionReferences().mapNotNull { catalog.find(it.reference)?.id }.toHashSet()
        return references.filterTo(linkedSetOf()) { reference ->
            val image = catalog.find(reference)
            image?.creation == null && image?.id !in inUse
        }
    }

    suspend fun countSessions(references: Set<String>): Int {
        val ids = references.mapNotNull { catalog.find(it)?.id }.toSet()
        if (ids.isEmpty()) return 0
        return parts.loadImageSessionReferences().asSequence()
            .filter { catalog.find(it.reference)?.id in ids }
            .map { it.sessionId }.distinct().count()
    }

    private fun adopt(entry: MediaImageEntry, useImageIdForTitle: Boolean = false): CatalogImage? {
        catalog.find(entry.reference)?.let { return it }
        if (entry.reference.startsWith(LibraryImageReferencePrefix)) return null
        val alias = catalog.alias(entry.reference)
        val local = originals.local(entry.reference)
        if (local != null && local.parentFile?.name == AttachmentRepository.ImageDraftDirName) return null
        val file = local?.takeIf { catalog.relative(it) != null }
            ?: entry.reference.takeIf { it.startsWith("data:image/") }?.let(::decodeInline)
        return if (file == null) {
            catalog.put(CatalogImage(aliases = setOf(alias), time = entry.time, useImageIdForTitle = useImageIdForTitle))
        } else {
            registerFile(file, setOf(alias), time = entry.time, useImageIdForTitle = useImageIdForTitle)
        }
    }

    private fun decodeInline(reference: String): File? {
        val separator = reference.indexOf(',')
        if (separator < 0 || !reference.substring(0, separator).endsWith(";base64")) return null
        val encoded = reference.substring(separator + 1)
        return try {
            originals.store(ImageBytes { output ->
                Base64.getDecoder().wrap(encoded.byteInputStream(Charsets.US_ASCII)).use { it.copyTo(output) }
            })
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: java.io.IOException) {
            null
        }
    }

    private fun registerFile(
        file: File,
        aliases: Set<String> = emptySet(),
        name: String? = null,
        time: Long? = null,
        useImageIdForTitle: Boolean = false,
    ): CatalogImage {
        val relative = requireNotNull(catalog.relative(file))
        val owner = catalog.owner(file)?.takeUnless { it.deleted }
        val size = owner?.size ?: originals.readSize(file)
        return if (owner == null) {
            val originalName = if (useImageIdForTitle) name else name ?: file.name
            catalog.put(CatalogImage(path = relative, aliases = aliases, name = originalName,
                time = time ?: file.lastModified(), size = size, useImageIdForTitle = useImageIdForTitle))
        } else {
            catalog.put(owner.copy(aliases = owner.aliases + aliases, name = owner.name ?: name, size = size))
        }
    }
}
