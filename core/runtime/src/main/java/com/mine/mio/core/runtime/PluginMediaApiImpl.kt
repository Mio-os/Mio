package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import java.io.ByteArrayOutputStream
import java.io.OutputStream

// 插件媒体只读宿主实现（core:runtime）：直连统一 MediaRepository，
// 复用 SHA-256 去重、图库元数据、可复用 R2 公网链接与按需流式 Base64 导出。
class PluginMediaApiImpl(
    private val media: MediaRepository,
) : PluginMediaApi {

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
        val out = BoundedByteArrayOutputStream(MAX_BASE64_BYTES)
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

    private class BoundedByteArrayOutputStream(private val maxBytes: Int) : OutputStream() {
        private val buffer = ByteArrayOutputStream()

        override fun write(b: Int) {
            ensureCapacity(1)
            buffer.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            ensureCapacity(len)
            buffer.write(b, off, len)
        }

        fun toString(charsetName: String): String = buffer.toString(charsetName)

        private fun ensureCapacity(extra: Int) {
            if (buffer.size() + extra > maxBytes) {
                throw IllegalArgumentException("媒体体积超过插件 Base64 导出上限（约 9MB 原图）")
            }
        }
    }

    companion object {
        // 12 MiB Base64 ≈ 9 MiB 原始图片字节，防超大图片撑爆 Rhino 沙箱堆内存。
        const val MAX_BASE64_BYTES = 12 * 1024 * 1024
    }
}
