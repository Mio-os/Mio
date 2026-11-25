package com.mine.mio.core.runtime

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Base64

// 插件媒体宿主实现（core:runtime）：直连 MediaRepository 与 VideoGenerationService，
// 提供图片元信息/公网链接/Base64、图片导入删除与本地视频作品读取。
class PluginMediaApiImpl(
    private val media: MediaRepository,
    private val videos: VideoGenerationService? = null,
) : PluginMediaApi {
    private val files = PluginMediaFiles(media, videos)

    override suspend fun fileInfo(reference: String) = files.info(reference)
    override suspend fun fileDigest(reference: String, offset: Long, length: Long) = files.digest(reference, offset, length)
    override suspend fun openBody(reference: String, offset: Long, length: Long) = files.body(reference, offset, length)

    override suspend fun getInfo(reference: String): PluginMediaInfoDto {
        val ref = reference.trim()
        val info = media.imageInfo(ref)
        return PluginMediaInfoDto(
            reference = ref,
            title = info.title,
            mime = info.mime.orEmpty(),
            sizeBytes = info.sizeBytes,
            width = info.width,
            height = info.height,
            sha256 = info.sha256,
            hasLocal = info.localFile != null,
            hasCloud = info.hasCloudObject,
            sourceUrl = info.sourceUrl,
            deleted = info.deleted,
        )
    }

    override suspend fun outboundUrl(reference: String): String? {
        val ref = reference.trim()
        if (ref.startsWith("https://")) return ref
        return try {
            media.outboundImageUrl(ref)
        } catch (_: MediaRelayNotConfigured) {
            null
        }
    }

    override suspend fun toBase64(reference: String): PluginMediaBase64Dto {
        val ref = reference.trim()
        val info = media.imageInfo(ref)
        if (info.deleted) throw MediaImageDeleted()
        val out = BoundedByteArrayOutputStream(MAX_IMAGE_BASE64_BYTES)
        media.exportBase64(ref, out)
        val b64 = out.toString(Charsets.US_ASCII.name())
        val rawSize = info.sizeBytes?.toInt() ?: ((b64.length.toLong() * 3L) / 4L).toInt()
        return PluginMediaBase64Dto(
            reference = ref,
            mime = info.mime?.ifBlank { null } ?: "image/png",
            base64 = b64,
            sizeBytes = rawSize,
            sha256 = info.sha256,
        )
    }

    override suspend fun importImage(base64: String, name: String): String {
        val cleaned = base64.substringAfter("base64,", base64).trim()
        if (cleaned.isBlank()) throw IllegalArgumentException("base64 不能为空")
        if (cleaned.length > MAX_IMAGE_BASE64_BYTES) throw IllegalArgumentException("导入图片超过 9MB 上限")
        val bytes = Base64.getDecoder().decode(cleaned)
        return media.importImage(ImageBytes { it.write(bytes) }, name.trim().ifBlank { "plugin.png" })
    }

    override suspend fun deleteImages(references: List<String>): Int {
        val clean = references.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return 0
        return media.deleteImages(clean)
    }

    override suspend fun getVideoInfo(reference: String): PluginVideoInfoDto? {
        val svc = videos ?: return null
        val id = parseVideoId(reference)
        val task = svc.tasks.first().firstOrNull { it.id == id } ?: return null
        val file = svc.file(task)?.takeIf { it.isFile }
        return PluginVideoInfoDto(
            id = task.id,
            reference = "mio-video://v1/${task.id}",
            prompt = task.prompt,
            profileName = task.profileName,
            phase = task.phase.name.lowercase(),
            durationMs = task.durationMs,
            width = task.width,
            height = task.height,
            sizeBytes = file?.length(),
            hasLocal = file != null,
        )
    }

    override suspend fun videoToBase64(reference: String): PluginVideoBase64Dto {
        val svc = videos ?: throw IllegalStateException("视频服务不可用")
        val id = parseVideoId(reference)
        val task = svc.tasks.first().firstOrNull { it.id == id } ?: throw IllegalArgumentException("视频不存在：$reference")
        val file = svc.file(task)?.takeIf { it.isFile } ?: throw IllegalStateException("本地视频原件缺失：$reference")
        val len = file.length()
        if (len > MAX_VIDEO_RAW_BYTES) throw IllegalArgumentException("视频体积超过 16MB 插件导出上限")
        val b64 = Base64.getEncoder().encodeToString(file.readBytes())
        return PluginVideoBase64Dto(
            reference = "mio-video://v1/${task.id}",
            mime = "video/mp4",
            base64 = b64,
            sizeBytes = len.toInt(),
        )
    }

    private fun parseVideoId(reference: String): String =
        reference.trim().removePrefix(VIDEO_REF_PREFIX).trim()
            .ifBlank { throw IllegalArgumentException("无效的视频引用：$reference") }

    private class BoundedByteArrayOutputStream(private val maxBytes: Int) : OutputStream() {
        private val buffer = ByteArrayOutputStream()
        override fun write(b: Int) { ensureCapacity(1); buffer.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { ensureCapacity(len); buffer.write(b, off, len) }
        fun toString(charsetName: String): String = buffer.toString(charsetName)
        private fun ensureCapacity(extra: Int) {
            if (buffer.size() + extra > maxBytes) {
                throw IllegalArgumentException("媒体体积超过插件 Base64 导出上限（约 9MB 原图）")
            }
        }
    }

    companion object {
        private const val VIDEO_REF_PREFIX = "mio-video://v1/"
        const val MAX_IMAGE_BASE64_BYTES = 12 * 1024 * 1024
        const val MAX_VIDEO_RAW_BYTES = 16L * 1024L * 1024L
    }
}
