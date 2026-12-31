package com.mine.mio.core.tools.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mine.mio.core.domain.media.EncodedImageBytes
import com.mine.mio.core.domain.media.ImageBounds
import com.mine.mio.core.domain.media.PlatformMediaCodec
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min
import kotlin.math.sqrt

// Android 平台媒体编解码实现：BitmapFactory + ExifInterface + MediaExtractor。
// 通过 toolAndroidModule 注入 PlatformMediaCodec，供 core:network 与 core:tools 共用。
object AndroidMediaCodec : PlatformMediaCodec {

    override fun probeImage(file: File): ImageBounds? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return ImageBounds(bounds.outWidth, bounds.outHeight, bounds.outMimeType)
    }

    override fun encodeJpeg(
        file: File,
        maxEdge: Int,
        maxPixels: Long,
        quality: Int,
        normalizeExif: Boolean,
    ): EncodedImageBytes? {
        if (!file.isFile || maxEdge <= 0 || maxPixels <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val (targetW, targetH) = computeTargetSize(bounds.outWidth, bounds.outHeight, maxEdge, maxPixels)
        // 先用 2 的幂次采样省解码内存且不缩到目标以下，剩余缩放交由 createScaledBitmap 精确收口
        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, targetW, targetH)
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null

        var scaled: Bitmap? = null
        var finalBitmap: Bitmap? = null
        return try {
            val nextScaled = if (decoded.width > targetW || decoded.height > targetH) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            scaled = nextScaled
            val nextFinal = if (normalizeExif) {
                try {
                    normalizeByExif(nextScaled, file.absolutePath)
                } catch (_: Exception) {
                    nextScaled
                }
            } else {
                nextScaled
            }
            finalBitmap = nextFinal

            val out = ByteArrayOutputStream()
            val width = nextFinal.width
            val height = nextFinal.height
            val ok = nextFinal.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
            if (!ok) null else EncodedImageBytes(out.toByteArray(), width, height, "image/jpeg")
        } finally {
            if (finalBitmap != null && finalBitmap !== scaled && !finalBitmap.isRecycled) finalBitmap.recycle()
            if (scaled != null && scaled !== decoded && !scaled.isRecycled) scaled.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    override fun isVideoReadable(file: File): Boolean {
        if (!file.isFile) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.path)
            (0 until extractor.trackCount).any {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    internal fun computeTargetSize(width: Int, height: Int, maxEdge: Int, maxPixels: Long): Pair<Int, Int> {
        var scale = 1.0
        val longEdge = maxOf(width, height)
        if (longEdge > maxEdge) {
            scale = min(scale, maxEdge.toDouble() / longEdge.toDouble())
        }
        val pixels = width.toLong() * height.toLong()
        if (pixels > maxPixels) {
            scale = min(scale, sqrt(maxPixels.toDouble() / pixels.toDouble()))
        }
        if (scale >= 1.0) return width to height
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    internal fun computeSampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) {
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
}
