package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.attachment.filekind.FileMagic
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.network.media.JvmMediaCodec
import java.io.File
import java.util.Base64

// 已编码图片：raw base64 + mime（供各 provider body 拼装 data URL / inlineData）
internal data class EncodedImage(val mime: String, val base64: String)

// 图片 → base64：GIF 原样保留，其余经 PlatformMediaCodec 按 Exif 归一方向 → JPEG q85 压缩；
// 上限 8000px（低于 OpenAI 等接口单边 8192px 限制）/ 4M 像素（避免多图原图 base64 OOM）
internal object ImageEncoder {
    internal const val MAX_DIMENSION = 8_000
    internal const val MAX_PIXELS = 4_000_000L
    private const val JPEG_QUALITY = 85

    @Volatile
    var codec: PlatformMediaCodec = JvmMediaCodec

    fun encode(url: String, mediaCodec: PlatformMediaCodec = codec): EncodedImage? {
        val file = urlToFile(url) ?: return null
        if (!file.exists()) return null
        // 魔数嗅探走统一判定层（2026-11-13 起私有 guessMimeType 退役）：GIF 原样直传，
        // 其余（含魔数不中/非图）一律重编码 JPEG——解码失败自然回 null，行为与旧实现一致
        val magic = FileMagic.sniff(FileClassifier.readHead(file, 32))
        return if (magic != null && magic.kind == FileKind.Image && magic.mime == "image/gif") {
            EncodedImage("image/gif", Base64.getEncoder().encodeToString(file.readBytes()))
        } else {
            val encoded = mediaCodec.encodeJpeg(
                file = file,
                maxEdge = MAX_DIMENSION,
                maxPixels = MAX_PIXELS,
                quality = JPEG_QUALITY,
                normalizeExif = true,
            ) ?: return null
            EncodedImage(encoded.mimeType, Base64.getEncoder().encodeToString(encoded.bytes))
        }
    }

    // 必须经 AttachmentPaths.localPathOf 解码落库 url（百分号转义形态），并拒绝含 `..` 的路径穿越
    private fun urlToFile(url: String): File? {
        val path = AttachmentPaths.localPathOf(url) ?: return null
        if (path.isBlank() || path.split('/', '\\').any { it == ".." }) return null
        return File(path)
    }
}
