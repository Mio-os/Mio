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
    val held = if (completionMode == CompletionMode.STREAMING_REPAIR) holdTrailingHalfTag(s1) else s1
    val protected = protectFenceLines(held)
    // 记录 S1→protected 的变化（半标签暂扣或围栏插空行）
    val baseEdits = buildBaseEdits(s1, held, protected)
    val baseMap = PiecewiseIntervalMap(baseEdits, s1.length, protected.length)
    val formulas = mutableListOf<String>()
    if (!latexEnabled || ('$' !in protected && '\\' !in protected)) {
        return PreprocessedMarkdown(
            s2Text = protected,
            formulas = formulas,
            s1ToS2 = baseMap,
        )
    }
    val (s2, mathEdits) = extractMathWithMap(protected, formulas, formulaIndexOffset)
    val mathMap = PiecewiseIntervalMap(mathEdits, protected.length, s2.length)
    val formulaS1Ends = IntArray(mathEdits.size) { idx ->
        baseMap.mapBackward(mathEdits[idx].from, EndpointAffinity.TRAILING).span.end
    }
    return PreprocessedMarkdown(
        s2Text = s2,
        formulas = formulas,
        s1ToS2 = PiecewiseIntervalMap.compose(baseMap, mathMap),
        formulaS1Ends = formulaS1Ends,
    )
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

private fun isOddBackslashes(content: String, idx: Int): Boolean {
    var i = idx - 1
    var count = 0
    while (i >= 0 && content[i] == '\\') {
        count++
        i--
    }
    return count % 2 == 1
}
