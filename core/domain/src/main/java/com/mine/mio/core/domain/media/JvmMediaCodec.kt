package com.mine.mio.core.domain.media

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.attachment.filekind.FileMagic
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.AffineTransformOp
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.min
import kotlin.math.sqrt

// 纯 JVM 默认媒体编解码实现：基于标准 JDK ImageIO / BufferedImage + 纯 Kotlin EXIF 方向解析与视频容器校验。
// Android 运行期通过 DI 注入 AndroidMediaCodec（BitmapFactory + ExifInterface + MediaExtractor）；
// 桌面 JVM / 服务器与跨平台单测直接使用本实现。
object JvmMediaCodec : PlatformMediaCodec {

    override fun probeImage(file: File): ImageBounds? {
        if (!file.isFile) return null
        val sniffedMime = runCatching {
            FileMagic.sniff(FileClassifier.readHead(file, 32))?.takeIf { it.kind == FileKind.Image }?.mime
        }.getOrNull()
        return runCatching {
            ImageIO.createImageInputStream(file)?.use { iis ->
                val readers = ImageIO.getImageReaders(iis)
                if (!readers.hasNext()) return@use null
                val reader = readers.next()
                try {
                    reader.input = iis
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w <= 0 || h <= 0) return@use null
                    val fmt = reader.formatName?.lowercase()?.let { "image/$it" }
                    ImageBounds(w, h, sniffedMime ?: fmt)
                } finally {
                    reader.dispose()
                }
            }
        }.getOrNull()
    }

    override fun encodeJpeg(
        file: File,
        maxEdge: Int,
        maxPixels: Long,
        quality: Int,
        normalizeExif: Boolean,
    ): EncodedImageBytes? {
        if (!file.isFile || maxEdge <= 0 || maxPixels <= 0L) return null
        val source = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
        val oriented = if (normalizeExif) applyExifOrientation(source, readJpegExifOrientation(file)) else source
        val (targetW, targetH) = computeTargetSize(oriented.width, oriented.height, maxEdge, maxPixels)
        val rgb = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, targetW, targetH)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(oriented, 0, 0, targetW, targetH, null)
        } finally {
            g.dispose()
        }
        val bytes = writeJpegBytes(rgb, quality) ?: return null
        return EncodedImageBytes(bytes = bytes, width = targetW, height = targetH, mimeType = "image/jpeg")
    }

    override fun isVideoReadable(file: File): Boolean {
        if (!file.isFile || file.length() < 12L) return false
        val head = runCatching { FileClassifier.readHead(file, 32) }.getOrNull() ?: return false
        if (head.size < 12) return false
        // MP4 / MOV / M4V / 3GP（ISO BMFF：前 4 字节 box size，4..7 为 "ftyp"）
        if (head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        ) return true
        // WebM / Matroska（EBML 头 0x1A 45 DF A3）
        if (head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) return true
        // AVI（RIFF....AVI ）
        if (head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
            head[8] == 'A'.code.toByte() && head[9] == 'V'.code.toByte() &&
            head[10] == 'I'.code.toByte() && head[11] == ' '.code.toByte()
        ) return true
        // Ogg / FLV
        if (head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() &&
            head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte()
        ) return true
        if (head[0] == 'F'.code.toByte() && head[1] == 'L'.code.toByte() && head[2] == 'V'.code.toByte()) return true
        return false
    }

    private fun computeTargetSize(width: Int, height: Int, maxEdge: Int, maxPixels: Long): Pair<Int, Int> {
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

    private fun writeJpegBytes(image: BufferedImage, quality: Int): ByteArray? = runCatching {
        val out = ByteArrayOutputStream()
        val writers = ImageIO.getImageWritersByFormatName("jpeg")
        if (!writers.hasNext()) {
            if (!ImageIO.write(image, "jpeg", out)) return@runCatching null
            return@runCatching out.toByteArray()
        }
        val writer = writers.next()
        try {
            ImageIO.createImageOutputStream(out).use { ios ->
                writer.output = ios
                val param = writer.defaultWriteParam
                if (param.canWriteCompressed()) {
                    param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                    param.compressionQuality = quality.coerceIn(1, 100) / 100f
                }
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        out.toByteArray()
    }.getOrNull()

    private fun applyExifOrientation(src: BufferedImage, orientation: Int): BufferedImage {
        val w = src.width.toDouble()
        val h = src.height.toDouble()
        val tx = AffineTransform()
        val swapDims: Boolean
        when (orientation) {
            2 -> { tx.scale(-1.0, 1.0); tx.translate(-w, 0.0); swapDims = false }
            3 -> { tx.translate(w, h); tx.rotate(Math.PI); swapDims = false }
            4 -> { tx.scale(1.0, -1.0); tx.translate(0.0, -h); swapDims = false }
            6 -> { tx.translate(h, 0.0); tx.rotate(Math.PI / 2.0); swapDims = true }
            8 -> { tx.translate(0.0, w); tx.rotate(-Math.PI / 2.0); swapDims = true }
            else -> return src
        }
        val dstW = if (swapDims) src.height else src.width
        val dstH = if (swapDims) src.width else src.height
        val dst = BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB)
        return AffineTransformOp(tx, AffineTransformOp.TYPE_BILINEAR).filter(src, dst)
    }

    // 轻量 JPEG APP1 EXIF Orientation（Tag 0x0112）读取；非 JPEG 或无 EXIF 返回 1（正常方向）。
    private fun readJpegExifOrientation(file: File): Int = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 12L) return@use 1
            if (raf.readUnsignedShort() != 0xFFD8) return@use 1
            while (raf.filePointer + 4 <= raf.length()) {
                val marker = raf.readUnsignedShort()
                if (marker == 0xFFDA || marker == 0xFFD9) break
                val length = raf.readUnsignedShort()
                if (length < 2) break
                val payloadLen = length - 2
                if (marker == 0xFFE1 && payloadLen >= 14) {
                    val data = ByteArray(payloadLen)
                    raf.readFully(data)
                    return@use parseExifOrientation(data)
                } else {
                    raf.skipBytes(payloadLen)
                }
            }
            1
        }
    }.getOrDefault(1)

    private fun parseExifOrientation(data: ByteArray): Int {
        if (data.size < 14) return 1
        if (data[0] != 'E'.code.toByte() || data[1] != 'x'.code.toByte() ||
            data[2] != 'i'.code.toByte() || data[3] != 'f'.code.toByte() ||
            data[4] != 0.toByte() || data[5] != 0.toByte()
        ) return 1
        val tiff = 6
        val little = data[tiff] == 'I'.code.toByte() && data[tiff + 1] == 'I'.code.toByte()
        val big = data[tiff] == 'M'.code.toByte() && data[tiff + 1] == 'M'.code.toByte()
        if (!little && !big) return 1
        fun u16(off: Int): Int = if (little) {
            (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)
        } else {
            ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)
        }
        fun u32(off: Int): Int = if (little) {
            (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8) or
                ((data[off + 2].toInt() and 0xFF) shl 16) or ((data[off + 3].toInt() and 0xFF) shl 24)
        } else {
            ((data[off].toInt() and 0xFF) shl 24) or ((data[off + 1].toInt() and 0xFF) shl 16) or
                ((data[off + 2].toInt() and 0xFF) shl 8) or (data[off + 3].toInt() and 0xFF)
        }
        val ifdOffset = u32(tiff + 4)
        val ifdStart = tiff + ifdOffset
        if (ifdStart < tiff || ifdStart + 2 > data.size) return 1
        val count = u16(ifdStart)
        for (i in 0 until count) {
            val entry = ifdStart + 2 + i * 12
            if (entry + 12 > data.size) break
            if (u16(entry) == 0x0112) return u16(entry + 8)
        }
        return 1
    }
}
