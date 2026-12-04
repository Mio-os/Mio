package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.model.cache.WeightedLruCache

/** One source index serves preview, visible groups and line numbers; never re-tokenize individual lines. */
internal class CodeLineIndex(val source: String) {
    val starts: IntArray
    val maxLineUnits: Int
    init {
        val offsets = ArrayList<Int>().apply { add(0) }
        var longest = 0
        var units = 0
        source.forEachIndexed { index, ch ->
            if (ch == '\n') {
                longest = maxOf(longest, units)
                units = 0
                offsets += index + 1
            } else units += if (ch == '\t') 4 else if (ch.code >= 0x2e80) 2 else 1
        }
        starts = offsets.toIntArray()
        maxLineUnits = maxOf(longest, units)
    }
    val lines: Int get() = starts.size
    fun end(lineExclusive: Int): Int = if (lineExclusive < starts.size) starts[lineExclusive] - 1 else source.length
}

internal object CodeLineIndexes {
    private val cache = WeightedLruCache<String, CodeLineIndex>(64, 8L * 1024 * 1024) { key, index ->
        key.length * 2L + index.starts.size * 4L
    }
    private val preparation = SharedPreparation(cache)
    fun get(code: String) = cache.get(code)
    suspend fun prepare(code: String) = preparation.get(code) { CodeLineIndex(code) }
    fun trimToFraction(fraction: Float) = cache.trimToFraction(fraction)
    fun clear() = cache.clear()
}
