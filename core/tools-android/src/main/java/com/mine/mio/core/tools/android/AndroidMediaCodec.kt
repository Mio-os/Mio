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

        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge, maxPixels)
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null

        val oriented = if (normalizeExif) {
            try {
                normalizeByExif(decoded, file.absolutePath)
            } catch (_: Exception) {
                decoded
            }
        } else {
            decoded
        }

        val finalBitmap = if (maxOf(oriented.width, oriented.height) > maxEdge) {
            val scale = maxEdge.toFloat() / maxOf(oriented.width, oriented.height)
            Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * scale).toInt().coerceAtLeast(1),
                (oriented.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            oriented
        }

        val out = ByteArrayOutputStream()
        val width = finalBitmap.width
        val height = finalBitmap.height
        val ok = finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
        if (finalBitmap !== oriented) finalBitmap.recycle()
        if (oriented !== decoded) oriented.recycle()
        decoded.recycle()
        if (!ok) return null
        return EncodedImageBytes(out.toByteArray(), width, height, "image/jpeg")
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

    private fun computeSampleSize(width: Int, height: Int, maxEdge: Int, maxPixels: Long): Int {
        var sample = 1
        while ((width / sample).toLong() * (height / sample) > maxPixels ||
            width / (sample * 2) >= maxEdge ||
            height / (sample * 2) >= maxEdge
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
}
