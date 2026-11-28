package com.mine.mio.core.repository.util

import com.mine.mio.core.domain.repository.MediaImageSize
import java.io.File
import java.io.RandomAccessFile

// 纯 Kotlin 图像头与 EXIF 方向探测器：零平台依赖，覆盖 PNG / GIF / BMP / WebP / JPEG（含 Exif IFD0 Orientation）。
internal object ImageHeaderProbe {

    fun probe(file: File, fallback: ImageBoundsDecoder = NoOpImageBoundsDecoder): ProbedImageBounds? {
        if (!file.isFile || file.length() < 10) return null
        val builtin = runCatching { probeBuiltin(file) }.getOrNull()
        if (builtin != null) return builtin
        return runCatching { fallback.decode(file) }.getOrNull()
    }

    fun displaySize(bounds: ProbedImageBounds?): MediaImageSize? {
        val raw = bounds?.let { MediaImageSize.from(it.width, it.height) } ?: return null
        return if (bounds.swappedOrientation) MediaImageSize(raw.height, raw.width) else raw
    }

    private fun probeBuiltin(file: File): ProbedImageBounds? {
        val head = ByteArray(32)
        val n = file.inputStream().use { it.read(head) }
        if (n < 10) return null
        return when {
            isPng(head, n) -> parsePng(head)
            isGif(head, n) -> parseGif(head)
            isBmp(head, n) -> parseBmp(head)
            isWebp(head, n) -> parseWebp(head, n)
            isJpeg(head, n) -> parseJpeg(file)
            else -> null
        }
    }

    private fun isPng(b: ByteArray, n: Int) = n >= 24 &&
        b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()

    private fun parsePng(b: ByteArray): ProbedImageBounds? {
        val w = u32be(b, 16)
        val h = u32be(b, 20)
        return if (w > 0 && h > 0) ProbedImageBounds(w, h, "image/png") else null
    }

    private fun isGif(b: ByteArray, n: Int) = n >= 10 &&
        b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()

    private fun parseGif(b: ByteArray): ProbedImageBounds? {
        val w = u16le(b, 6)
        val h = u16le(b, 8)
        return if (w > 0 && h > 0) ProbedImageBounds(w, h, "image/gif") else null
    }

    private fun isBmp(b: ByteArray, n: Int) = n >= 26 &&
        b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()

    private fun parseBmp(b: ByteArray): ProbedImageBounds? {
        val w = s32le(b, 18)
        val h = kotlin.math.abs(s32le(b, 22))
        return if (w > 0 && h > 0) ProbedImageBounds(w, h, "image/bmp") else null
    }

    private fun isWebp(b: ByteArray, n: Int) = n >= 16 &&
        b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
        b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()

    private fun parseWebp(b: ByteArray, n: Int): ProbedImageBounds? {
        val tag = String(b, 12, 4, Charsets.US_ASCII)
        val (w, h) = when (tag) {
            "VP8 " -> {
                if (n < 30 || b[23] != 0x9D.toByte() || b[24] != 0x01.toByte() || b[25] != 0x2A.toByte()) return null
                (u16le(b, 26) and 0x3FFF) to (u16le(b, 28) and 0x3FFF)
            }
            "VP8L" -> {
                if (n < 25 || b[20] != 0x2F.toByte()) return null
                val bits = s32le(b, 21)
                ((bits and 0x3FFF) + 1) to (((bits ushr 14) and 0x3FFF) + 1)
            }
            "VP8X" -> {
                if (n < 30) return null
                (u24le(b, 24) + 1) to (u24le(b, 27) + 1)
            }
            else -> return null
        }
        return if (w > 0 && h > 0) ProbedImageBounds(w, h, "image/webp") else null
    }

    private fun isJpeg(b: ByteArray, n: Int) = n >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()

    private fun parseJpeg(file: File): ProbedImageBounds? = RandomAccessFile(file, "r").use { raf ->
        val end = raf.length()
        if (end < 4) return null
        raf.seek(2)
        var width = 0
        var height = 0
        var orientation = 1
        var sawOrientation = false
        while (raf.filePointer + 2 <= end) {
            var byteVal = raf.readUnsignedByte()
            while (byteVal != 0xFF && raf.filePointer < end) byteVal = raf.readUnsignedByte()
            if (byteVal != 0xFF) break
            var marker = raf.readUnsignedByte()
            while (marker == 0xFF && raf.filePointer < end) marker = raf.readUnsignedByte()
            if (marker == 0xD9 || marker == 0xDA) break // EOI / SOS
            if (marker in 0xD0..0xD8 || marker == 0x01) continue
            if (raf.filePointer + 2 > end) break
            val segLen = raf.readUnsignedShort()
            if (segLen < 2 || raf.filePointer + segLen - 2 > end) break
            val segStart = raf.filePointer
            val payloadLen = segLen - 2
            when {
                marker == 0xE1 && !sawOrientation && payloadLen >= 14 -> {
                    val buf = ByteArray(payloadLen.coerceAtMost(65536))
                    raf.readFully(buf)
                    parseExifOrientation(buf)?.let {
                        orientation = it
                        sawOrientation = true
                    }
                }
                isSofMarker(marker) && payloadLen >= 5 -> {
                    raf.readUnsignedByte() // precision
                    height = raf.readUnsignedShort()
                    width = raf.readUnsignedShort()
                }
            }
            if (width > 0 && height > 0 && sawOrientation) break
            raf.seek(segStart + payloadLen)
        }
        if (width <= 0 || height <= 0) return null
        val swapped = orientation in 5..8
        ProbedImageBounds(width, height, "image/jpeg", swappedOrientation = swapped)
    }

    private fun isSofMarker(m: Int) = m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC

    private fun parseExifOrientation(data: ByteArray): Int? {
        if (data.size < 14) return null
        if (data[0] != 'E'.code.toByte() || data[1] != 'x'.code.toByte() ||
            data[2] != 'i'.code.toByte() || data[3] != 'f'.code.toByte() ||
            data[4] != 0.toByte() || data[5] != 0.toByte()
        ) return null
        val tiff = 6
        val le = when {
            data[tiff] == 'I'.code.toByte() && data[tiff + 1] == 'I'.code.toByte() -> true
            data[tiff] == 'M'.code.toByte() && data[tiff + 1] == 'M'.code.toByte() -> false
            else -> return null
        }
        val ifdOffset = readU32(data, tiff + 4, le)
        val ifdPos = tiff + ifdOffset
        if (ifdOffset < 8 || ifdPos + 2 > data.size) return null
        val count = readU16(data, ifdPos, le)
        var pos = ifdPos + 2
        for (i in 0 until count) {
            if (pos + 12 > data.size) break
            val tag = readU16(data, pos, le)
            if (tag == 0x0112) {
                return readU16(data, pos + 8, le)
            }
            pos += 12
        }
        return null
    }

    private fun readU16(b: ByteArray, o: Int, le: Boolean): Int =
        if (le) u16le(b, o) else ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun readU32(b: ByteArray, o: Int, le: Boolean): Int =
        if (le) s32le(b, o) else u32be(b, o)

    private fun u16le(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u24le(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16)

    private fun s32le(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun u32be(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
}
