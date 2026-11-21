package com.mine.minechat.core.designsystem.theme

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.SparseBooleanArray
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.BitSet

/** 本地字体自己能绘制的字符。Paint 单独测量会把系统回退字形也算进去。 */
internal class FontGlyphCoverage private constructor(
    private val mapped: BitSet,
    typeface: Typeface,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        textSize = 128f
    }
    private val visible = SparseBooleanArray()
    private val chars = CharArray(2)
    private val bounds = Rect()

    @Synchronized
    fun supports(codePoint: Int): Boolean {
        if (!mapped[codePoint]) return false
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) return true
        val cached = visible.indexOfKey(codePoint)
        if (cached >= 0) return visible.valueAt(cached)
        val count = Character.toChars(codePoint, chars, 0)
        paint.getTextBounds(chars, 0, count, bounds)
        val hasInk = !bounds.isEmpty
        visible.put(codePoint, hasInk)
        return hasInk
    }

    companion object {
        /** 随字体在 IO 线程加载，完成后只保留字符位图。 */
        fun load(file: File, typeface: Typeface): FontGlyphCoverage? {
            return try {
                file.inputStream().channel.use { channel ->
                    val size = channel.size()
                    if (size !in 12L..Int.MAX_VALUE.toLong()) return null
                    val data = channel.map(FileChannel.MapMode.READ_ONLY, 0, size)
                    val cmap = data.findCharacterMap() ?: return null
                    val subtable = cmap.unicodeSubtable() ?: return null
                    val mapped = if (subtable.u16(0) == 4) subtable.bmpCoverage() else subtable.fullCoverage()
                    FontGlyphCoverage(mapped, typeface)
                }
            } catch (_: IOException) {
                null
            } catch (_: IndexOutOfBoundsException) {
                null // 截断的字体目录或映射表
            } catch (_: IllegalArgumentException) {
                null // 表的长度、区间或偏移不合法
            }
        }
    }
}

private fun ByteBuffer.u16(index: Int): Int = getShort(index).toInt() and 0xffff

private fun ByteBuffer.section(offset: Int, size: Int): ByteBuffer {
    require(size >= 0 && offset in 0..limit() - size)
    return duplicate().apply {
        position(offset)
        limit(offset + size)
    }.slice()
}

private fun ByteBuffer.findCharacterMap(): ByteBuffer? {
    // TTC 与 Typeface.Builder 默认选择相同的第一张脸。
    val directory = if (getInt(0) == 0x74746366) getInt(12) else 0
    val tableCount = u16(directory + 4)
    for (index in 0 until tableCount) {
        val record = directory + 12 + 16 * index
        if (getInt(record) == 0x636d6170) { // cmap
            return section(getInt(record + 8), getInt(record + 12))
        }
    }
    return null
}

// Android Minikin 对 Unicode cmap 的优先顺序，由 platform 和 encoding 两个 uint16 组成。
private val unicodeEncodings = intArrayOf(0x3000a, 6, 4, 0x30001, 3, 2, 1, 0)

private fun ByteBuffer.unicodeSubtable(): ByteBuffer? {
    var bestRank = unicodeEncodings.size
    var best: ByteBuffer? = null
    for (index in 0 until u16(2)) {
        val record = 4 + 8 * index
        val rank = unicodeEncodings.indexOf(getInt(record))
        if (rank !in 0 until bestRank) continue
        val offset = getInt(record + 4)
        val size = when (u16(offset)) {
            4 -> u16(offset + 2)
            12 -> getInt(offset + 4)
            else -> continue
        }
        best = section(offset, size)
        bestRank = rank
    }
    return best
}

/** Format 4 按段存 BMP 码点。glyphId 0 是 .notdef，不计入覆盖。 */
private fun ByteBuffer.bmpCoverage(): BitSet {
    val covered = BitSet()
    val segments = u16(6) / 2
    val starts = 16 + 2 * segments
    val deltas = starts + 2 * segments
    val offsets = deltas + 2 * segments
    var previousEnd = -1
    for (i in 0 until segments) {
        val start = u16(starts + i * 2)
        val end = u16(14 + i * 2)
        require(start > previousEnd && start <= end)
        previousEnd = end
        val delta = u16(deltas + i * 2)
        val rangeEntry = offsets + i * 2
        val rangeOffset = u16(rangeEntry)
        if (rangeOffset == 0) {
            covered.set(start, end + 1)
            val missing = -delta and 0xffff
            if (missing in start..end) covered.clear(missing)
        } else {
            for (code in start..end) {
                val glyph = u16(rangeEntry + rangeOffset + 2 * (code - start))
                if (glyph != 0 && ((glyph + delta) and 0xffff) != 0) covered.set(code)
            }
        }
    }
    return covered
}

/** Format 12 按连续区间存储整个 Unicode 范围，可一次填充整段。 */
private fun ByteBuffer.fullCoverage(): BitSet {
    val covered = BitSet()
    val groups = getInt(12)
    require(groups in 0..(limit() - 16) / 12)
    var previousEnd = -1
    for (i in 0 until groups) {
        val record = 16 + 12 * i
        val start = getInt(record)
        val end = getInt(record + 4)
        require(start > previousEnd && start <= end && end <= Character.MAX_CODE_POINT)
        previousEnd = end
        val first = if (getInt(record + 8) == 0) start + 1 else start
        covered.set(first, end + 1)
    }
    return covered
}
