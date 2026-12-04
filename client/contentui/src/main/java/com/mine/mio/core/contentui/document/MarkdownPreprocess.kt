package com.mine.mio.core.contentui.document

import com.mine.mio.core.contentui.document.holdTrailingHalfTag
import com.mine.mio.core.contentui.render.protectFenceLines

// S1 → S2 解析预处理（带精确分段区间映射）：
// 1) STREAMING_REPAIR 下暂扣尾部半标签（TERMINAL 不暂扣）；
// 2) 围栏行保护（防 HTML 块吞掉紧邻围栏行）；
// 3) 公式预抽取（latexEnabled=true 时抽 $$…$$ / \[…\] / $…$ / \(…\) 为占位符，记录每处精确编辑区间）。
internal data class PreprocessedMarkdown(
    val s2Text: String,
    val formulas: List<String>,
    val s1ToS2: PiecewiseIntervalMap,
    val formulaS1Ends: IntArray = IntArray(0),
)

private val PRE_CODE_REGEX = Regex("```[\\s\\S]*?```|~~~[\\s\\S]*?~~~|```[\\s\\S]*$|~~~[\\s\\S]*$|`[^`\\n]*`")
private val PRE_BLOCK_MATH = listOf(
    Regex("\\$\\$([\\s\\S]+?)\\$\\$"),
    Regex("\\\\\\[([\\s\\S]+?)\\\\\\]"),
)
private val PRE_INLINE_MATH = listOf(
    Regex("\\$(?!\\$)(?=\\S)([^$\\n]*?[^\\s$\\n])\\$(?![\\$\\d])"),
    Regex("\\\\\\(([^\\n]+?)\\\\\\)"),
)

internal fun preprocessMarkdownForAst(
    s1: String,
    latexEnabled: Boolean,
    completionMode: CompletionMode,
    formulaIndexOffset: Int = 0,
): PreprocessedMarkdown {
    val (normalized, normMap) = normalizeLineEndingsWithMap(s1)
    val held = if (completionMode == CompletionMode.STREAMING_REPAIR) holdTrailingHalfTag(normalized) else normalized
    val protected = protectFenceLines(held)
    // 记录 normalized→protected 的变化（半标签暂扣或围栏插空行），并与 CRLF 规范化映射复合
    val baseEdits = buildBaseEdits(normalized, held, protected)
    val rawBaseMap = PiecewiseIntervalMap(baseEdits, normalized.length, protected.length)
    val baseMap = if (normMap.edits.isEmpty()) rawBaseMap else PiecewiseIntervalMap.compose(normMap, rawBaseMap)
    val (tableFixed, tableEdits) = repairTableSeparators(protected)
    val preMathMap = if (tableEdits.isEmpty()) baseMap else {
        PiecewiseIntervalMap.compose(baseMap, PiecewiseIntervalMap(tableEdits, protected.length, tableFixed.length))
    }
    val formulas = mutableListOf<String>()
    if (!latexEnabled || ('$' !in tableFixed && '\\' !in tableFixed)) {
        return PreprocessedMarkdown(
            s2Text = tableFixed,
            formulas = formulas,
            s1ToS2 = preMathMap,
        )
    }
    val (s2, mathEdits) = extractMathWithMap(tableFixed, formulas, formulaIndexOffset)
    val mathMap = PiecewiseIntervalMap(mathEdits, tableFixed.length, s2.length)
    val formulaS1Ends = IntArray(mathEdits.size) { idx ->
        preMathMap.mapBackward(mathEdits[idx].from, EndpointAffinity.TRAILING).span.end
    }
    return PreprocessedMarkdown(
        s2Text = s2,
        formulas = formulas,
        s1ToS2 = PiecewiseIntervalMap.compose(preMathMap, mathMap),
        formulaS1Ends = formulaS1Ends,
    )
}

private fun normalizeLineEndingsWithMap(s1: String): Pair<String, PiecewiseIntervalMap> {
    if (s1.indexOf('\r') < 0) return s1 to PiecewiseIntervalMap.identity(s1.length)
    val out = StringBuilder(s1.length)
    val edits = ArrayList<IntervalEdit>()
    var i = 0
    val len = s1.length
    while (i < len) {
        val c = s1[i]
        if (c == '\r') {
            if (i + 1 < len && s1[i + 1] == '\n') {
                val outPos = out.length
                edits += IntervalEdit(SourceSpan(i, i + 1), SourceSpan(outPos, outPos), SpanRelation.REPLACED)
                out.append('\n')
                i += 2
            } else {
                out.append('\n')
                i++
            }
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString() to PiecewiseIntervalMap(edits, len, out.length)
}

private fun buildBaseEdits(s1: String, held: String, protected: String): List<IntervalEdit> {
    val edits = mutableListOf<IntervalEdit>()
    if (protected != held) {
        // protectFenceLines 只在围栏行前插入单个 '\n'；逐点记录插入位置以保住后续未改动块精确区间。
        var i = 0
        var j = 0
        while (i < held.length && j < protected.length) {
            if (held[i] == protected[j]) {
                i++
                j++
            } else {
                val startJ = j
                while (j < protected.length && protected[j] != held[i]) j++
                edits += IntervalEdit(SourceSpan(i, i), SourceSpan(startJ, j), SpanRelation.VIRTUAL)
            }
        }
        if (j < protected.length) {
            edits += IntervalEdit(SourceSpan(held.length, held.length), SourceSpan(j, protected.length), SpanRelation.VIRTUAL)
        } else if (i < held.length) {
            edits += IntervalEdit(SourceSpan(i, held.length), SourceSpan(j, j), SpanRelation.REPLACED)
        }
    }
    if (held.length < s1.length) {
        val pos = protected.length
        edits += IntervalEdit(SourceSpan(held.length, s1.length), SourceSpan(pos, pos), SpanRelation.REPLACED)
    }
    return edits
}

private fun extractMathWithMap(
    content: String,
    formulas: MutableList<String>,
    formulaIndexOffset: Int = 0,
): Pair<String, List<IntervalEdit>> {
    val codeRanges = PRE_CODE_REGEX.findAll(content).map { it.range }.toList()
    val hits = buildList<Triple<IntRange, String, Boolean>> {
        fun collect(regex: Regex, block: Boolean) {
            var codeIdx = 0
            for (match in regex.findAll(content)) {
                val range = match.range
                while (codeIdx < codeRanges.size && codeRanges[codeIdx].last < range.first) codeIdx++
                if (codeIdx < codeRanges.size && codeRanges[codeIdx].first <= range.last) continue
                if (!isEscapedDollarMatch(content, match)) {
                    add(Triple(range, match.groupValues[1], block))
                }
            }
        }
        PRE_BLOCK_MATH.forEach { collect(it, block = true) }
        PRE_INLINE_MATH.forEach { collect(it, block = false) }
    }.sortedBy { it.first.first }
    if (hits.isEmpty()) return content to emptyList()

    // 去重重叠匹配（块公式与行内公式若重叠保留先出现者）
    val nonOverlapping = ArrayList<Triple<IntRange, String, Boolean>>(hits.size)
    var lastEnd = -1
    for (h in hits) {
        if (h.first.first > lastEnd) {
            nonOverlapping += h
            lastEnd = h.first.last
        }
    }

    val sb = StringBuilder(content.length)
    val edits = ArrayList<IntervalEdit>(nonOverlapping.size)
    var cursor = 0
    nonOverlapping.forEachIndexed { idx, (range, rawLatex, block) ->
        formulas += rawLatex.trim()
        if (range.first > cursor) sb.append(content, cursor, range.first)
        val toStart = sb.length
        val token = "${if (block) "B" else "I"}${formulaIndexOffset + idx}"
        sb.append(token)
        val toEnd = sb.length
        edits += IntervalEdit(
            from = SourceSpan(range.first, range.last + 1),
            to = SourceSpan(toStart, toEnd),
            relation = SpanRelation.REPLACED,
        )
        cursor = range.last + 1
    }
    if (cursor < content.length) sb.append(content, cursor, content.length)
    return sb.toString() to edits
}

private fun isEscapedDollarMatch(content: String, match: MatchResult): Boolean {
    if (!match.value.startsWith("$")) return false
    return isOddBackslashes(content, match.range.first) || isOddBackslashes(content, match.range.last)
}

internal fun isOddBackslashes(content: String, idx: Int): Boolean {
    var i = idx - 1
    var count = 0
    while (i >= 0 && content[i] == '\\') {
        count++
        i--
    }
    return count % 2 == 1
}

private val TABLE_SEP_CELL = Regex("^\\s*:?-{1,}:?\\s*$")
private val QUOTE_PREFIX = Regex("^(\\s*(?:>\\s*)+)")

// 容忍 AI 输出 GFM 表格时分隔行列数与表头不一致（如 16 列表头配 15 列分隔行）：
// 跳过代码围栏，仅在相邻两行同为管道表格且第二行是纯分隔符行时按表头列数补齐或截齐分隔列，保留精确区间映射。
private fun repairTableSeparators(content: String): Pair<String, List<IntervalEdit>> {
    if ('|' !in content || '\n' !in content) return content to emptyList()
    val lineStarts = ArrayList<Int>()
    val lineEnds = ArrayList<Int>()
    var pos = 0
    while (pos <= content.length) {
        val nl = content.indexOf('\n', pos)
        val end = if (nl >= 0) nl else content.length
        lineStarts += pos
        lineEnds += end
        if (nl < 0) break
        pos = nl + 1
    }
    if (lineStarts.size < 2) return content to emptyList()

    var fenceChar = '\u0000'
    var fenceLen = 0
    var sb: StringBuilder? = null
    var copied = 0
    val edits = ArrayList<IntervalEdit>()

    for (i in lineStarts.indices) {
        val raw = content.substring(lineStarts[i], lineEnds[i]).trimEnd('\r')
        val trimmed = raw.trimStart()
        val indent = raw.length - trimmed.length
        val marker = fenceMarker(trimmed)
        if (fenceLen > 0) {
            if (marker != null && marker[0] == fenceChar && marker.length >= fenceLen && trimmed.trimEnd() == marker) {
                fenceLen = 0
                fenceChar = '\u0000'
            }
            continue
        }
        if (indent <= 3 && marker != null) {
            fenceChar = marker[0]
            fenceLen = marker.length
            continue
        }
        if (i == 0 || '|' !in raw) continue
        val prevRaw = content.substring(lineStarts[i - 1], lineEnds[i - 1]).trimEnd('\r')
        if ('|' !in prevRaw) continue

        val quoteA = QUOTE_PREFIX.find(prevRaw)?.value.orEmpty()
        val quoteB = QUOTE_PREFIX.find(raw)?.value.orEmpty()
        if (quoteA.count { it == '>' } != quoteB.count { it == '>' }) continue

        val sepBody = raw.substring(quoteB.length).trim()
        val sepCells = splitTableCells(sepBody) ?: continue
        if (sepCells.isEmpty() || !sepCells.all { TABLE_SEP_CELL.matches(it) }) continue

        val headerBody = prevRaw.substring(quoteA.length).trim()
        val headerCells = splitTableCells(headerBody) ?: continue
        if (headerCells.size < 2 || headerCells.size == sepCells.size) continue

        val repairedCells = List(headerCells.size) { col ->
            sepCells.getOrNull(col)?.trim()?.takeIf { it.isNotEmpty() } ?: "---"
        }
        val leadingPipe = sepBody.startsWith('|')
        val trailingPipe = sepBody.endsWith('|')
        val repairedBody = buildString {
            if (leadingPipe) append('|')
            repairedCells.forEachIndexed { idx, cell ->
                if (idx > 0) append('|')
                append(cell)
            }
            if (trailingPipe) append('|')
        }
        val hasCr = lineEnds[i] > lineStarts[i] && content[lineEnds[i] - 1] == '\r'
        val replacement = quoteB + repairedBody + if (hasCr) "\r" else ""
        val out = sb ?: StringBuilder(content.length + 32).also { sb = it }
        out.append(content, copied, lineStarts[i])
        val toStart = out.length
        out.append(replacement)
        val toEnd = out.length
        edits += IntervalEdit(SourceSpan(lineStarts[i], lineEnds[i]), SourceSpan(toStart, toEnd), SpanRelation.REPLACED)
        copied = lineEnds[i]
    }

    val out = sb ?: return content to emptyList()
    if (copied < content.length) out.append(content, copied, content.length)
    return out.toString() to edits
}

internal fun fenceMarker(trimmed: String): String? {
    val ch = trimmed.firstOrNull() ?: return null
    if (ch != '`' && ch != '~') return null
    val n = trimmed.takeWhile { it == ch }.length
    if (n < 3) return null
    if (ch == '`' && trimmed.substring(n).contains('`')) return null
    return trimmed.substring(0, n)
}

private fun splitTableCells(line: String): List<String>? {
    if ('|' !in line) return null
    val start = if (line.startsWith('|')) 1 else 0
    val end = if (line.endsWith('|') && !isOddBackslashes(line, line.length - 1)) line.length - 1 else line.length
    if (end <= start) return null
    val cells = ArrayList<String>()
    var cellStart = start
    var i = start
    while (i < end) {
        if (line[i] == '|' && !isOddBackslashes(line, i)) {
            cells += line.substring(cellStart, i)
            cellStart = i + 1
        }
        i++
    }
    cells += line.substring(cellStart, end)
    return cells
}
