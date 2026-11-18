package com.mine.minechat.core.repository

import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.AtomicFile
import android.util.LruCache
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileKind
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.domain.repository.MediaImageTime
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.network.media.MediaGatewayClient
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import org.json.JSONObject

internal class MediaOriginalFiles(private val upload: File) {
    private val directory = File(upload, "media")
    private val records = File(directory, ".records")
    private val metadata = LruCache<FileStamp, MediaImageInfo>(256)
    private val legacyReferences by lazy {
        directory.listFiles().orEmpty().mapNotNull { file ->
            val match = LegacyIndex.matchEntire(file.name) ?: return@mapNotNull null
            val original = readAtomic(file)?.takeIf { it.matches(OriginalName) } ?: return@mapNotNull null
            original to "$MediaReferencePrefix${match.groupValues[1]}/${match.groupValues[2]}"
        }.toMap()
    }

    fun local(reference: String): File? {
        val path = AttachmentPaths.localPathOf(reference)
        path?.let(::File)?.takeIf(File::isFile)?.let { return it }
        val name = if (reference.startsWith(MediaReferencePrefix)) {
            val id = reference.removePrefix(MediaReferencePrefix).replace('/', '-')
            if (id.matches(StoredId)) readAtomic(File(directory, ".$id")) else null
        } else record(reference)?.optString("file")
        return name?.takeIf { it.matches(OriginalName) }?.let { File(directory, it) }?.takeIf(File::isFile)
    }

    fun remote(reference: String): String? {
        val alias = record(reference)?.optString("remote")?.takeIf { it.startsWith(MediaReferencePrefix) }
        return alias ?: reference.takeIf { it.startsWith(MediaReferencePrefix) }
            ?: local(reference)?.takeIf { it.parentFile == directory }?.let { legacyReferences[it.name] }
    }

    fun expectedHash(reference: String): String? =
        reference.substringAfterLast('/').takeIf {
            reference.startsWith("${MediaReferencePrefix}r2-") && it.matches(Sha256)
        } ?: record(reference)?.optString("sha256")?.takeIf { it.matches(Sha256) }

    fun recordCloudHash(reference: String, hash: String) {
        if (expectedHash(reference) == null) update(reference) { it.put("sha256", hash) }
    }

    fun associate(reference: String, remote: String?, file: File?) {
        update(reference) { value ->
            if (remote != null && remote != reference) value.put("remote", remote)
            if (file?.parentFile == directory) value.put("file", file.name)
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
        val bounds = imageBounds(file)
        val size = displaySize(file, bounds)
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
            mime = bounds.outMimeType ?: FileMagic.sniff(FileClassifier.readHead(file, 32))?.mime,
            sizeBytes = stamp.size,
            width = size?.width,
            height = size?.height,
        ).also { metadata.put(stamp, it) }
    }

    fun readSize(file: File): MediaImageSize? = displaySize(file, imageBounds(file))

    private fun imageBounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        try {
            BitmapFactory.decodeFile(file.path, this)
        } catch (_: RuntimeException) {
            // Broken legacy images keep an unknown size and remain in the catalog.
        }
    }

    private fun displaySize(file: File, bounds: BitmapFactory.Options): MediaImageSize? {
        val size = MediaImageSize.from(bounds.outWidth, bounds.outHeight) ?: return null
        val orientation = try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: java.io.IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return when (orientation) {
            ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270 ->
                MediaImageSize(size.height, size.width)
            else -> size
        }
    }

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
                else -> BitmapFactory.Options().run {
                    inJustDecodeBounds = true
                    BitmapFactory.decodeFile(stage.path, this)
                    val mime = outMimeType
                    check(!limitForRelay && outWidth > 0 && outHeight > 0 && mime?.startsWith("image/") == true) {
                        "无法识别图片格式"
                    }
                    android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                        ?.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "img"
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
        if (!value.has("created")) {
            value.put("created", System.currentTimeMillis()).put("title", "生成图片")
                .put("description", description)
        }
    }

    private fun record(reference: String): JSONObject? =
        readAtomic(recordFile(reference))?.let(::JSONObject)

    private fun update(reference: String, update: (JSONObject) -> Unit) = synchronized(this) {
        val value = record(reference) ?: JSONObject()
        update(value)
        writeAtomic(recordFile(reference), value.toString())
    }

    private fun recordFile(reference: String): File {
        val key = AttachmentPaths.localPathOf(reference)?.let { path ->
            File(path).relativeToOrNull(upload)?.invariantSeparatorsPath?.let { "upload/$it" }
        } ?: reference
        return File(records, mediaHex(MessageDigest.getInstance("SHA-256").digest(key.toByteArray())))
    }

    private fun readAtomic(file: File): String? = synchronized(this) {
        try {
            AtomicFile(file).readFully().toString(Charsets.UTF_8)
        } catch (_: java.io.FileNotFoundException) {
            null
        }
    }

    private fun writeAtomic(file: File, value: String) = synchronized(this) {
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            stream.write(value.toByteArray())
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }

    private fun sourceTitle(source: String) =
        Uri.parse(source).lastPathSegment?.takeIf(String::isNotBlank) ?: "链接图片"

    private data class FileStamp(val path: String, val size: Long, val modified: Long)
    private companion object {
        val Sha256 = Regex("[a-f0-9]{64}")
        val OriginalName = Regex("[a-f0-9]{64}\\.(png|jpg|gif|webp)")
        val StoredId = Regex("[a-zA-Z0-9_-]{1,257}")
        val LegacyIndex = Regex("\\.((?:r2-[a-f0-9]{64})|[a-f0-9]{32})-([a-f0-9]{32}|[a-f0-9]{64})")
    }
}

internal fun uri(file: File): String = Uri.fromFile(file).toString()
internal fun mediaHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
