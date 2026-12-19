package com.mine.mio.core.tools.local.google

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.local.resolvePermittedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 谷歌识图（以图搜图）：AI 概览 + 视觉匹配 + 相似商品。
 * - 自动兼容公网 URL、`mio-image://v1/...` 图库引用、`file://`、工作区/上传本地路径与 base64；
 * - 省略 `image_source`（或传 `latest`）时自动取当前会话最近一条带图消息的图片；
 * - 已配置 R2 云存储时自动把图库/本地图转为公网直链走最稳的 `uploadbyurl`，否则走浏览器上传通道。
 */
internal class GoogleLensTool(
    private val grabber: GoogleGrabber,
    private val bases: List<File>,
    private val media: MediaRepository?,
    private val messages: MessageRepository?,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_lens",
        description = "使用 Google Lens 以图搜索，返回图像概览、视觉匹配和商品结果。支持直接搜用户刚刚发来的图片（可省略 image_source）、公网 URL、mio-image:// 图库引用、本地文件路径或 base64。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("image_source", buildJsonObject {
                        put("type", "string")
                        put("description", "可选：公网图片 URL、mio-image:// 图库引用、本地文件路径或 base64；省略或传 latest 时自动搜索当前对话最近一张图片")
                    })
                },
            )
            put("required", buildJsonArray { })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawSource = jsonStr(arguments["image_source"]).trim()
        val effectiveSource = if (rawSource.isEmpty() || rawSource.equals("latest", ignoreCase = true)) {
            latestSessionImageReference(call.sessionId)
                ?: return fail("未提供 image_source，且当前会话中没有找到可搜索的图片")
        } else {
            rawSource
        }

        // 1. 公网 URL 直走 uploadbyurl（最稳）
        if (isHttpUrl(effectiveSource)) {
            return searchByPublicUrl(effectiveSource)
        }

        // 2. 图库引用（mio-image:// / mio-media://）：优先尝试 R2 公网中转，不可用则取本地原图上传
        if (isMediaReference(effectiveSource)) {
            tryOutboundPublicUrl(effectiveSource)?.let { publicUrl ->
                return searchByPublicUrl(publicUrl)
            }
            val localFile = runSuspendCatching { media?.localCopy(effectiveSource) }.getOrNull()
                ?.takeIf { it.isFile && it.length() in 1..MAX_LOCAL_BYTES }
                ?: return fail("图库图片不存在或无法读取：$effectiveSource")
            val bytes = withContext(Dispatchers.IO) { readBoundedBytes(localFile, MAX_LOCAL_BYTES.toInt()) }
                ?.takeIf { it.isNotEmpty() }
                ?: return fail("无法读取图库图片或体积超限：$effectiveSource")
            return grabber.uploadAndFormatLens(bytes)
        }

        // 3. 本地文件或 base64：若已配 R2 云存储，先入库取公网直链；否则直接走浏览器文件上传
        val bytes = withContext(Dispatchers.IO) { resolveImageBytes(effectiveSource, call) }
            ?: return fail("图片未找到或无法解码（支持公网 URL / mio-image:// / 本地路径 / base64）：$effectiveSource")
        tryRelayBytesToPublicUrl(bytes)?.let { publicUrl ->
            return searchByPublicUrl(publicUrl)
        }
        return grabber.uploadAndFormatLens(bytes)
    }

    private suspend fun searchByPublicUrl(url: String): ToolResultContent =
        grabber.grabStructured("lens|$url", GoogleUrl.lensByUrl(url), GoogleScript.lens()) {
            GoogleJson.formatLensOrNull(it)
        }

    private suspend fun latestSessionImageReference(sessionId: String): String? {
        val repo = messages ?: return null
        if (sessionId.isBlank()) return null
        val timeline = runSuspendCatching { repo.getTimeline(sessionId) }.getOrNull() ?: return null
        for (msg in timeline.messages.asReversed()) {
            val img = msg.parts.asReversed().firstOrNull { it is ChatMessagePart.Image } as? ChatMessagePart.Image
            if (img != null && img.url.isNotBlank()) return img.url.trim()
        }
        return null
    }

    private suspend fun tryOutboundPublicUrl(reference: String): String? {
        val repo = media ?: return null
        if (!repo.settings.value.connected) return null
        return runSuspendCatching { repo.outboundImageUrl(reference) }.getOrNull()?.takeIf(::isHttpUrl)
    }

    private suspend fun tryRelayBytesToPublicUrl(bytes: ByteArray): String? {
        val repo = media ?: return null
        if (!repo.settings.value.connected) return null
        val ref = runSuspendCatching {
            repo.importImage(ImageBytes { out -> out.write(bytes) }, "lens_query.jpg")
        }.getOrNull() ?: return null
        return runSuspendCatching { repo.outboundImageUrl(ref) }.getOrNull()?.takeIf(::isHttpUrl)
    }

    private fun resolveImageBytes(source: String, call: ToolCallContext): ByteArray? {
        val trimmed = source.trim()
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            val b64 = base64Of(trimmed) ?: return null
            return decodeBoundedImageBase64(b64)
        }
        val b64 = base64Of(trimmed)
        if (b64 != null) {
            return decodeBoundedImageBase64(b64)
        }
        if (trimmed.length > MAX_LOCAL_PATH_CHARS) return null
        val permitted = resolvePermittedImage(source, bases, call) ?: return null
        if (!permitted.isFile || permitted.length() !in 1..MAX_LOCAL_BYTES) return null
        val bytes = readBoundedBytes(permitted, MAX_LOCAL_BYTES.toInt()) ?: return null
        return bytes.takeIf(::isSupportedImageMagic)
    }

    private fun decodeBoundedImageBase64(b64: String): ByteArray? {
        if (b64.isEmpty() || b64.length > MAX_BASE64_CHARS) return null
        return runCatching { Base64.getMimeDecoder().decode(b64) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() && it.size <= MAX_LOCAL_BYTES && isSupportedImageMagic(it) }
    }

    private fun readBoundedBytes(file: File, maxBytes: Int): ByteArray? = runCatching {
        val out = ByteArrayOutputStream(minOf(file.length().coerceAtLeast(0L), maxBytes.toLong()).toInt())
        val buf = ByteArray(8 * 1024)
        var total = 0
        file.inputStream().use { input ->
            while (true) {
                val want = minOf(buf.size, maxBytes + 1 - total)
                val n = input.read(buf, 0, want)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        out.toByteArray()
    }.getOrNull()

    private fun base64Of(source: String): String? {
        val s = source.trim()
        if (s.startsWith("data:", ignoreCase = true)) {
            val idx = s.indexOf("base64,", ignoreCase = true)
            if (idx >= 0) {
                val payload = s.substring(idx + "base64,".length).trim()
                return payload.takeIf { it.isNotEmpty() && it.length <= MAX_BASE64_CHARS }
            }
            return null
        }
        if (s.length < 128 || s.length > MAX_BASE64_CHARS || s.any { it.isWhitespace() }) return null
        return if (BASE64_RE.matches(s)) s else null
    }

    private fun isHttpUrl(raw: String): Boolean =
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)

    private fun isMediaReference(raw: String): Boolean =
        raw.startsWith(LibraryImageReferencePrefix) || raw.startsWith(MediaReferencePrefix)

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)

    internal companion object {
        const val MAX_LOCAL_BYTES = 8L * 1024 * 1024
        // 8 MiB 原图的 Base64 编码上限（含 MIME 每 76 字符换行余量），在解码前即拦截超大载荷防 OOM。
        const val MAX_BASE64_CHARS = (((MAX_LOCAL_BYTES + 2L) / 3L) * 4L + ((MAX_LOCAL_BYTES / 57L) + 1L) * 2L).toInt()
        private const val MAX_LOCAL_PATH_CHARS = 4096
        private val VALID_BMP_DIB_SIZES = setOf(12, 40, 52, 56, 64, 108, 124)
        val BASE64_RE = Regex("^[A-Za-z0-9+/]+={0,2}$")

        // 严格魔数校验：仅放行 PNG / JPEG / GIF / WebP / BMP / AVIF，杜绝将文本/密钥文件伪装成图片上传外泄。
        fun isSupportedImageMagic(bytes: ByteArray): Boolean =
            isPng(bytes) || isJpeg(bytes) || isGif(bytes) || isWebp(bytes) || isBmp(bytes) || isAvif(bytes)

        private fun isPng(b: ByteArray): Boolean = b.size >= 8 &&
            b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() &&
            b[4] == 0x0D.toByte() && b[5] == 0x0A.toByte() && b[6] == 0x1A.toByte() && b[7] == 0x0A.toByte()

        private fun isJpeg(b: ByteArray): Boolean = b.size >= 3 &&
            b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()

        private fun isGif(b: ByteArray): Boolean = b.size >= 6 &&
            (matchesAscii(b, 0, "GIF87a") || matchesAscii(b, 0, "GIF89a"))

        private fun isWebp(b: ByteArray): Boolean = b.size >= 12 &&
            matchesAscii(b, 0, "RIFF") && matchesAscii(b, 8, "WEBP")

        private fun isBmp(b: ByteArray): Boolean {
            if (b.size < 26 || b[0] != 0x42.toByte() || b[1] != 0x4D.toByte()) return false
            // BITMAPFILEHEADER reserved1 & reserved2 (bytes 6..9) 必须全 0，阻断以 "BM" 开头的纯文本误判。
            if (b[6] != 0.toByte() || b[7] != 0.toByte() || b[8] != 0.toByte() || b[9] != 0.toByte()) return false
            val dataOffset = readLeUInt32(b, 10)
            val dibSize = readLeUInt32(b, 14)
            return dibSize in VALID_BMP_DIB_SIZES && dataOffset >= 14 + dibSize
        }

        private fun readLeUInt32(b: ByteArray, offset: Int): Int =
            (b[offset].toInt() and 0xFF) or
                ((b[offset + 1].toInt() and 0xFF) shl 8) or
                ((b[offset + 2].toInt() and 0xFF) shl 16) or
                ((b[offset + 3].toInt() and 0xFF) shl 24)

        private fun isAvif(b: ByteArray): Boolean {
            if (b.size < 12 || !matchesAscii(b, 4, "ftyp")) return false
            if (matchesAscii(b, 8, "avif") || matchesAscii(b, 8, "avis")) return true
            val boxSize = ((b[0].toInt() and 0xFF) shl 24) or
                ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or
                (b[3].toInt() and 0xFF)
            val limit = minOf(b.size, if (boxSize >= 16) boxSize else b.size)
            var offset = 16
            while (offset + 4 <= limit) {
                if (matchesAscii(b, offset, "avif") || matchesAscii(b, offset, "avis")) return true
                offset += 4
            }
            return false
        }

        private fun matchesAscii(bytes: ByteArray, offset: Int, expected: String): Boolean {
            if (offset + expected.length > bytes.size) return false
            for (i in expected.indices) {
                if ((bytes[offset + i].toInt() and 0xFF) != expected[i].code) return false
            }
            return true
        }
    }
}
