package com.mine.minechat.core.network.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import java.io.ByteArrayOutputStream
import java.io.File

/** 已编码图片：raw base64 + mime（供各 provider body 拼装 data URL / inlineData）。 */
internal data class EncodedImage(val mime: String, val base64: String)

/**
 * 图片 → base64（对齐 MR FileEncoder 压缩参数，不保守）：
 *   - GIF 原样保留（读原始字节转 base64）；
 *   - 其余解码 → 按 Exif 归一方向 → JPEG q85 压缩 → base64。
 * 压缩上限 maxDimension=10000、maxPixels=16M（即 4000 万像素以内不缩小，符合 4K 级别原图）。
 */
internal object ImageEncoder {
    private const val MAX_DIMENSION = 10_000
    private const val MAX_PIXELS = 16_000_000L
    private const val JPEG_QUALITY = 85

    fun encode(url: String): EncodedImage? {
        val file = urlToFile(url) ?: return null
        if (!file.exists()) return null
        val mime = guessMimeType(file)
        return if (mime == "image/gif") {
            EncodedImage("image/gif", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
        } else {
            compressToJpeg(file)?.let { EncodedImage("image/jpeg", it) }
        }
    }

    private fun compressToJpeg(file: File): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight) }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val normalized = try {
            normalizeByExif(bitmap, file.absolutePath)
        } catch (_: Exception) {
            bitmap
        }
        val out = ByteArrayOutputStream()
        normalized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (normalized !== bitmap) normalized.recycle()
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** 采样率取 2 的幂，令缩放后像素数 ≤ MAX_PIXELS 且长宽 ≤ MAX_DIMENSION。 */
    private fun computeSampleSize(width: Int, height: Int): Int {
        var sample = 1
        while ((width / sample).toLong() * (height / sample) > MAX_PIXELS ||
            width / sample > MAX_DIMENSION ||
            height / sample > MAX_DIMENSION
        ) {
            sample *= 2
        }
        return sample
    }

    private fun normalizeByExif(bitmap: Bitmap, path: String): Bitmap {
        val orientation = ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> Unit
        }
        if (matrix.isIdentity) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** 读文件头嗅探真实 mime（不含文件扩展名，避免误判）。 */
    private fun guessMimeType(file: File): String {
        val header = runCatching {
            ByteArray(16).also { buf -> file.inputStream().use { it.read(buf) } }
        }.getOrNull() ?: return "image/jpeg"
        return when {
            header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() -> "image/jpeg"
            header.size >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() -> "image/png"
            header.size >= 6 && header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() -> "image/gif"
            header.size >= 12 && header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() -> "image/webp"
            else -> "image/jpeg"
        }
    }

    /**
     * ⚠ 必须经 [AttachmentPaths.localPathOf] **解码**（2026-09-26 #18）：落库 url 是 `Uri.fromFile` 的
     * 百分号转义形态（物理名的扩展名取自用户文件名，可为中文/带空格），裸剥前缀得到不存在的路径
     * ⇒ `encode` 静默返回 null ⇒ 这张图**根本不进请求**，模型看不到它，UI 无任何提示。
     */
    private fun urlToFile(url: String): File? {
        val path = AttachmentPaths.localPathOf(url) ?: return null
        return if (path.isBlank()) null else File(path)
    }
}