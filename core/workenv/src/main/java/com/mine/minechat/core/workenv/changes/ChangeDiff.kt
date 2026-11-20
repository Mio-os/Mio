package com.mine.minechat.core.workenv.changes

import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets

internal data class LineDelta(val added: Int, val removed: Int, val binary: Boolean, val preview: String)

/** Linear-space Myers split; preserve newline terminators so a final newline is an edit. */
internal object ChangeDiff {
    fun compare(old: File?, new: File?, details: Boolean): LineDelta {
        var added = 0
        var removed = 0
        val preview = StringBuilder()
        fun emit(plus: Boolean, line: String, index: Int) {
            if (plus) added++ else removed++
            if (details && preview.length < 64_000) {
                preview.append(if (plus) "+ " else "- ").append(index + 1).append("  ")
                    .append(line.take(4000).trimEnd('\r', '\n'))
                if (line.length > 4000) preview.append("…")
                preview.append('\n')
            }
        }
        try {
            if (old == null || new == null || old == new) {
                val source = old ?: new
                source?.let { file -> lines(file, if (details && old != new) 4_001 else 0) { line, index ->
                    if (old != new) emit(new != null, line, index)
                } }
            } else {
                val a = buildList { lines(old) { line, _ -> add(line) } }
                val b = buildList { lines(new) { line, _ -> add(line) } }
                walk(a, b, 0, a.size, 0, b.size, ::emit)
            }
        } catch (_: CharacterCodingException) {
            return LineDelta(0, 0, true, "二进制文件")
        }
        if (preview.length >= 64_000) preview.append("…")
        return LineDelta(added, removed, false, preview.toString())
    }

    private fun lines(file: File, maxLine: Int = Int.MAX_VALUE, emit: (String, Int) -> Unit) {
        val decoder = StandardCharsets.UTF_8.newDecoder()
        file.inputStream().use { stream ->
            java.io.InputStreamReader(stream, decoder).buffered().use { reader ->
                val buffer = CharArray(8192)
                val line = StringBuilder()
                var index = 0
                var unfinished = false
                while (true) {
                    val size = reader.read(buffer)
                    if (size < 0) break
                    for (i in 0 until size) {
                        val c = buffer[i]
                        if (c == '\u0000') throw CharacterCodingException()
                        if (line.length < maxLine) line.append(c)
                        unfinished = c != '\n'
                        if (!unfinished) { emit(line.toString(), index++); line.setLength(0) }
                    }
                }
                if (unfinished) emit(line.toString(), index)
            }
        }
    }

    private fun walk(
        a: List<String>, b: List<String>, first: Int, last: Int, start: Int, end: Int,
        emit: (Boolean, String, Int) -> Unit,
    ) {
        var i = first
        var j = start
        var x = last
        var y = end
        while (i < x && j < y && a[i] == b[j]) { i++; j++ }
        while (i < x && j < y && a[x - 1] == b[y - 1]) { x--; y-- }
        if (i < x && j < y) {
            val shared = x - i + y - j < 2_048 || a.subList(i, x).toHashSet().let { left ->
                (j until y).any { b[it] in left }
            }
            val mid = if (shared) split(a, b, i, x, j, y) else null
            if (mid != null && mid != (i to j) && mid != (x to y)) {
                walk(a, b, i, mid.first, j, mid.second, emit)
                walk(a, b, mid.first, x, mid.second, y, emit)
                return
            }
        }
        for (k in i until x) emit(false, a[k], k)
        for (k in j until y) emit(true, b[k], k)
    }

    private fun split(a: List<String>, b: List<String>, i: Int, x: Int, j: Int, y: Int): Pair<Int, Int>? {
        val n = x - i
        val m = y - j
        val delta = n - m
        val half = (n + m + 1) / 2
        val offset = half + 1
        val forward = IntArray(2 * half + 3) { -1 }
        val reverse = forward.copyOf()
        forward[offset + 1] = 0
        reverse[offset + 1] = 0
        for (d in 0..half) {
            for (back in 0..1) {
                val v = if (back == 0) forward else reverse
                for (k in -d..d step 2) {
                    val idx = offset + k
                    var p = if (k == -d || (k != d && v[idx - 1] < v[idx + 1])) v[idx + 1] else v[idx - 1] + 1
                    var q = p - k
                    while (p < n && q < m && p >= 0 && q >= 0 &&
                        (if (back == 0) a[i + p] == b[j + q] else a[x - p - 1] == b[y - q - 1])) { p++; q++ }
                    v[idx] = p
                    val other = offset + delta - k
                    if (other !in v.indices || p > n || q > m) continue
                    if (back == 0 && delta % 2 != 0 && reverse[other] >= 0 && p + reverse[other] >= n) return i + p to j + q
                    if (back == 1 && delta % 2 == 0 && forward[other] >= 0 && p + forward[other] >= n) {
                        val fx = forward[other]
                        return i + fx to j + fx - (delta - k)
                    }
                }
            }
        }
        return null
    }
}
