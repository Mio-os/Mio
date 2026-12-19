package com.mine.mio.core.repository

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.attachment.filekind.FileMagic
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaImageTime
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.network.media.MediaGatewayClient
import com.mine.mio.core.repository.util.AtomicFileIo
import com.mine.mio.core.repository.util.ImageBoundsDecoder
import com.mine.mio.core.repository.util.ImageHeaderProbe
import com.mine.mio.core.repository.util.NoOpImageBoundsDecoder
import com.mine.mio.core.repository.util.SynchronizedLruCache
import com.mine.mio.core.repository.util.fileUriString
import com.mine.mio.core.repository.util.mimeToImageExtension
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestOutputStream
import java.security.MessageDigest

internal class MediaOriginalFiles(
    private val upload: File,
    private val fallbackDecoder: ImageBoundsDecoder = NoOpImageBoundsDecoder,
) {
    private val directory = File(upload, "media")
    private val records = File(directory, ".records")
    private val metadata = SynchronizedLruCache<FileStamp, MediaImageInfo>(256)

    fun local(reference: String): File? {
        val trimmed = reference.trim()
        if (trimmed.isEmpty() || LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed)) return null
        if (trimmed.startsWith("file:", ignoreCase = true)) {
            val candidate = LocalPathSecurity.parseSafeLocalFile(trimmed) ?: return null
            resolveContainedMediaFile(candidate)?.let { return it }
            if (LocalPathSecurity.isDeniedInternalAssetName(candidate.name)) return null
        } else if (LocalPathSecurity.hasNtfsAdsColon(trimmed) &&
            !trimmed.startsWith(MediaReferencePrefix) &&
            !trimmed.startsWith("http://") &&
            !trimmed.startsWith("https://") &&
            !trimmed.startsWith("data:") &&
            !trimmed.startsWith("content://")
        ) {
            return null
        }
        val name = if (reference.startsWith(MediaReferencePrefix)) {
            val id = reference.removePrefix(MediaReferencePrefix).replace('/', '-')
            if (id.matches(StoredId)) readAtomic(File(directory, ".$id")) else null
        } else record(reference)?.optString("file")
        return name?.takeIf { it.matches(OriginalName) }
            ?.let { resolveContainedMediaFile(File(directory, it)) }
    }

    private fun resolveContainedMediaFile(candidate: File): File? {
        val candidatePath = runCatching { candidate.toPath() }.getOrNull() ?: return null
        if (LocalPathSecurity.hasUncPathRoot(candidatePath) || LocalPathSecurity.hasNtfsAdsColon(candidatePath)) {
            return null
        }
        val realPath = runCatching { candidatePath.toRealPath() }.getOrNull() ?: return null
        if (LocalPathSecurity.hasNtfsAdsColon(realPath) || LocalPathSecurity.isDeniedInternalAssetFile(realPath)) {
            return null
        }
        if (!Files.isRegularFile(realPath)) return null
        val allowedRoots = listOf(upload, directory).mapNotNull { root ->
            runCatching { root.toPath().toRealPath() }.getOrNull()
        }
        val matchedRoot = allowedRoots.firstOrNull { root -> realPath.startsWith(root) && realPath != root }
            ?: return null
        if (hasHiddenInternalSegment(matchedRoot, realPath)) return null
        return realPath.toFile()
    }

    private fun hasHiddenInternalSegment(root: Path, target: Path): Boolean {
        val rel = root.relativize(target)
        for (i in 0 until rel.nameCount) {
            val seg = rel.getName(i).toString()
            val isDirSegment = i < rel.nameCount - 1
            if (isDirSegment && seg == AttachmentRepository.ImageDraftDirName) continue
            if (seg.startsWith(".")) return true
        }
        return false
    }

    fun remote(reference: String): String? {
        val alias = record(reference)?.optString("remote")?.takeIf { it.startsWith(MediaReferencePrefix) }
        return alias ?: reference.takeIf { it.startsWith(MediaReferencePrefix) }
    }

    fun expectedHash(reference: String): String? =
        reference.substringAfterLast('/').takeIf {
            reference.startsWith("${MediaReferencePrefix}r2-") && it.matches(Sha256)
        } ?: record(reference)?.optString("sha256")?.takeIf { it.matches(Sha256) }

    fun recordCloudHash(reference: String, hash: String) {
        if (expectedHash(reference) == null) update(reference) { it["sha256"] = JsonPrimitive(hash) }
    }

    fun associate(reference: String, remote: String?, file: File?) {
        update(reference) { value ->
            if (remote != null && remote != reference) value["remote"] = JsonPrimitive(remote)
            if (file?.parentFile == directory) value["file"] = JsonPrimitive(file.name)
        }
        if (reference.startsWith(MediaReferencePrefix) && file?.parentFile == directory) {
            val id = reference.removePrefix(MediaReferencePrefix).replace('/', '-')
            require(id.matches(StoredId))
            writeAtomic(File(directory, ".$id"), file.name)
        }
    }

    fun gallery(references: List<MediaImageEntry>): List<MediaImageEntry> {
        val entries = LinkedHashMap<String, MediaImageEntry>()
        for (entry in references.sortedByDescending { it.reference.startsWith(MediaReferencePrefix) }) {
            val file = local(entry.reference)
            val key = file?.absolutePath ?: entry.reference
            entries.putIfAbsent(key, entry)
        }
        for (file in sequenceOf(upload, directory).flatMap { it.listFiles().orEmpty().asSequence() }) {
            if (!file.isFile || file.name.startsWith(".") || file.length() == 0L) continue
            if (file.absolutePath in entries) continue
            val kind = FileClassifier.classify(file).kind
            if (kind == FileKind.Image) {
                entries[file.absolutePath] = MediaImageEntry(uri(file), file.lastModified())
            }
        }
        return entries.values.sortedByDescending { it.time ?: Long.MIN_VALUE }
    }

    fun describe(
        reference: String, local: File?, messageTime: Long?, remote: Boolean, knownSize: MediaImageSize? = null,
    ): MediaImageInfo {
        val source = reference.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val stored = record(local?.let(::uri) ?: reference)
        val original = local?.let(::describeFile)
        val size = knownSize ?: original?.size
        val created = stored?.optLong("created")?.takeIf { it > 0 }
        val modified = local?.lastModified()?.takeIf { it > 0 }
        val timeKind = when {
            created != null -> MediaImageTime.Created
            modified != null -> MediaImageTime.Modified
            messageTime != null -> MediaImageTime.Message
            else -> null
        }
        return MediaImageInfo(
            title = stored?.optString("title")?.takeIf(String::isNotBlank)
                ?: original?.title ?: source?.let(::sourceTitle) ?: "图片",
            localFile = local,
            sha256 = original?.sha256 ?: expectedHash(reference),
            mime = original?.mime,
            sizeBytes = original?.sizeBytes,
            width = size?.width,
            height = size?.height,
            time = created ?: modified ?: messageTime,
            timeKind = timeKind,
            description = stored?.optString("description")?.takeIf(String::isNotBlank),
            hasCloudObject = remote,
            sourceUrl = source,
        )
    }

    fun describeFile(file: File): MediaImageInfo {
        val stamp = FileStamp(file.path, file.length(), file.lastModified())
        metadata.get(stamp)?.let { return it }
        val bounds = ImageHeaderProbe.probe(file, fallbackDecoder)
        val size = ImageHeaderProbe.displaySize(bounds)
        return MediaImageInfo(
            title = file.name,
            localFile = file,
            sha256 = file.nameWithoutExtension.removePrefix("gen_").takeIf {
                file.parentFile == directory && it.matches(Sha256)
            } ?: file.inputStream().use { stream ->
                val hash = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
                mediaHex(hash.digest())
            },
            mime = bounds?.mime ?: FileMagic.sniff(FileClassifier.readHead(file, 32))?.mime,
            sizeBytes = stamp.size,
            width = size?.width,
            height = size?.height,
        ).also { metadata.put(stamp, it) }
    }

    fun readSize(file: File): MediaImageSize? = ImageHeaderProbe.displaySize(ImageHeaderProbe.probe(file, fallbackDecoder))

    fun store(
        image: ImageBytes,
        expectedHash: String? = null,
        expectedSize: Long? = null,
        limitForRelay: Boolean = true,
        validateStaged: ((File) -> Unit)? = null,
    ): File {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "无法创建本机媒体目录" }
        val stage = File.createTempFile(".image-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            stage.outputStream().use { raw ->
                val target = DigestOutputStream(raw, digest)
                image.writeTo(if (limitForRelay) MediaGatewayClient.boundedImageOutput(target) else target)
            }
            val actual = mediaHex(digest.digest())
            check((expectedHash == null || expectedHash == actual) &&
                (expectedSize == null || expectedSize == stage.length())) { "下载图片校验失败" }
            val extension = when (FileMagic.sniff(FileClassifier.readHead(stage, 32))?.mime) {
                "image/png" -> "png"
                "image/jpeg" -> "jpg"
                "image/gif" -> "gif"
                "image/webp" -> "webp"
                else -> {
                    val bounds = ImageHeaderProbe.probe(stage, fallbackDecoder)
                    val mime = bounds?.mime
                    check(!limitForRelay && bounds != null && bounds.width > 0 && bounds.height > 0 && mime?.startsWith("image/") == true) {
                        "无法识别图片格式"
                    }
                    mimeToImageExtension(mime)?.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "img"
                }
            }
            validateStaged?.invoke(stage)
            return File(directory, "$actual.$extension").also { file ->
                synchronized(this) {
                    check(file.isFile || stage.renameTo(file)) { "无法保存图片原件" }
                }
            }
        } finally {
            stage.delete()
        }
    }

    fun recordGenerated(file: File, description: String) = update(uri(file)) { value ->
        if ("created" !in value) {
            value["created"] = JsonPrimitive(System.currentTimeMillis())
            value["title"] = JsonPrimitive("生成图片")
            value["description"] = JsonPrimitive(description)
        }
    }

    private fun record(reference: String): JsonObject? =
        readAtomic(recordFile(reference))?.let { Json.parseToJsonElement(it).jsonObject }

    private fun update(reference: String, update: (MutableMap<String, JsonElement>) -> Unit) = synchronized(this) {
        val current = record(reference)?.toMutableMap() ?: LinkedHashMap()
        update(current)
        writeAtomic(recordFile(reference), JsonObject(current).toString())
    }

    private fun recordFile(reference: String): File {
        val key = AttachmentPaths.localPathOf(reference)?.let { path ->
            File(path).relativeToOrNull(upload)?.invariantSeparatorsPath?.let { "upload/$it" }
        } ?: reference
        return File(records, mediaHex(MessageDigest.getInstance("SHA-256").digest(key.toByteArray())))
    }

    private fun readAtomic(file: File): String? = synchronized(this) { AtomicFileIo.readTextOrNull(file) }

    private fun writeAtomic(file: File, value: String) = synchronized(this) { AtomicFileIo.writeText(file, value) }

    private fun sourceTitle(source: String): String =
        runCatching { URI(source).path?.trimEnd('/')?.substringAfterLast('/') }
            .getOrNull()?.takeIf(String::isNotBlank) ?: "链接图片"

    private fun JsonObject.optString(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.optLong(key: String): Long = this[key]?.jsonPrimitive?.longOrNull ?: 0L

    private data class FileStamp(val path: String, val size: Long, val modified: Long)
    private companion object {
        val Sha256 = Regex("[a-f0-9]{64}")
        val OriginalName = Regex("[a-f0-9]{64}\\.(png|jpg|gif|webp)")
        val StoredId = Regex("[a-zA-Z0-9_-]{1,257}")
    }
}

internal fun uri(file: File): String = fileUriString(file)
internal fun mediaHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
