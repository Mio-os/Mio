package com.mine.mio.core.contentui.document

import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.parser.LinkMap

// 流式增量编译的冻结前缀快照：仅保存已闭合、不可被后续纯追加回改的顶层块与前序坐标映射，
// 下一次纯追加只需对 s1.substring(s1CutOffset) 运行预处理、AST 解析与块构建。
internal data class StablePrefixSnapshot(
    val s1CutOffset: Int = 0,
    val s2CutOffset: Int = 0,
    val s1ToS2Edits: List<IntervalEdit> = emptyList(),
    val blocks: List<DocumentBlock> = emptyList(),
    val formulas: List<String> = emptyList(),
    val linkInfos: Map<String, LinkMap.LinkInfo> = emptyMap(),
    val linkDefinitions: Map<String, LinkDefinition> = emptyMap(),
    val codeCount: Int = 0,
    // 已冻结的顶层 AST 组计数（与 buildBlocksFromAst 的 slotOrdinal 严格 1:1，确保增量尾段与全量/冷编译产出完全一致的 doc:b<k>/doc:h<k>）。
    val topSlotOrdinal: Int = 0,
) {
    val isEmpty: Boolean get() = s1CutOffset == 0
}

internal data class CompileStats(
    val parsedChars: Int = 0,
    val fullRecompile: Boolean = true,
    val frozenBlockCount: Int = 0,
)

private val RawHtmlTags = setOf("script", "style", "pre", "textarea")
private val CloseStyleOrScript = Regex("</(style|script)\\s*>", RegexOption.IGNORE_CASE)
private val OpenStyleOrScript = Regex("<(style|script)\\b[^>]*>", RegexOption.IGNORE_CASE)

// 尾段出现无前置开标签的 </style> / </script> 时保守触发整篇回算。
internal fun hasUnmatchedClosingRawTag(tail: String): Boolean {
    val close = CloseStyleOrScript.find(tail) ?: return false
    val open = OpenStyleOrScript.find(tail)
    return open == null || open.range.first > close.range.first
}

// 扫描尾段，定位首个未闭合的跨行结构（代码围栏 / raw-text HTML / 块级公式 $$ 或 \[）起点；
// 冻结切点不得越过该位置，避免把跨空行的未闭合围栏或公式提前截断。
internal fun findFirstUnclosedConstructOffset(text: String, latexEnabled: Boolean): Int {
    var fenceChar = '\u0000'
    var fenceLen = 0
    var fenceStart = -1
    var rawTag: String? = null
    var rawTagStart = -1
    var mathKind = 0 // 0=none, 1=$$, 2=\[
    var mathStart = -1

    var lineStart = 0
    val len = text.length
    while (lineStart < len) {
        val nl = text.indexOf('\n', lineStart)
        val lineEnd = if (nl >= 0) nl else len
        val line = text.substring(lineStart, lineEnd).trimEnd('\r')
        val trimmed = line.trimStart()
        val indent = line.length - trimmed.length

        if (rawTag != null) {
            if (trimmed.contains("</$rawTag", ignoreCase = true)) {
                rawTag = null
                rawTagStart = -1
            }
            lineStart = if (nl >= 0) nl + 1 else len
            continue
        }

        val marker = fenceMarkerRun(trimmed)
        if (fenceLen > 0) {
            if (marker != null && marker[0] == fenceChar && marker.length >= fenceLen && trimmed.trimEnd() == marker) {
                fenceLen = 0
                fenceChar = '\u0000'
                fenceStart = -1
            }
            lineStart = if (nl >= 0) nl + 1 else len
            continue
        }

        if (indent <= 3 && marker != null) {
            fenceChar = marker[0]
            fenceLen = marker.length
            fenceStart = lineStart
            lineStart = if (nl >= 0) nl + 1 else len
            continue
        }

        if (indent <= 3) {
            val openedRaw = openRawTagName(trimmed)
            if (openedRaw != null) {
                rawTag = openedRaw
                rawTagStart = lineStart
                lineStart = if (nl >= 0) nl + 1 else len
                continue
            }
        }

        if (latexEnabled) {
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (c == '`' && mathKind == 0) {
                    val ticks = countRun(line, i, '`')
                    val closeIdx = findClosingBackticks(line, i + ticks, ticks)
                    i = if (closeIdx >= 0) closeIdx + ticks else i + ticks
                    continue
                }
                if (mathKind == 0) {
                    if (c == '$' && i + 1 < line.length && line[i + 1] == '$' && !isOddBackslashBefore(line, i)) {
                        mathKind = 1
                        mathStart = lineStart + i
                        i += 2
                        continue
                    }
                    if (c == '\\' && i + 1 < line.length && line[i + 1] == '[' && !isOddBackslashBefore(line, i)) {
                        mathKind = 2
                        mathStart = lineStart + i
                        i += 2
                        continue
                    }
                } else if (mathKind == 1) {
                    if (c == '$' && i + 1 < line.length && line[i + 1] == '$' && !isOddBackslashBefore(line, i)) {
                        mathKind = 0
                        mathStart = -1
                        i += 2
                        continue
                    }
                } else if (mathKind == 2) {
                    if (c == '\\' && i + 1 < line.length && line[i + 1] == ']' && !isOddBackslashBefore(line, i)) {
                        mathKind = 0
                        mathStart = -1
                        i += 2
                        continue
                    }
                }
                i++
            }
        }

        lineStart = if (nl >= 0) nl + 1 else len
    }

    var limit = len
    if (fenceStart >= 0 && fenceStart < limit) limit = fenceStart
    if (rawTagStart >= 0 && rawTagStart < limit) limit = rawTagStart
    if (mathStart >= 0 && mathStart < limit) limit = mathStart
    return limit
}

private fun fenceMarkerRun(trimmed: String): String? {
    val ch = trimmed.firstOrNull() ?: return null
    if (ch != '`' && ch != '~') return null
    val n = trimmed.takeWhile { it == ch }.length
    if (n < 3) return null
    val info = trimmed.substring(n)
    if (ch == '`' && info.contains('`')) return null
    return trimmed.substring(0, n)
}

private fun openRawTagName(trimmed: String): String? {
    if (!trimmed.startsWith("<") || trimmed.contains("</")) return null
    val name = trimmed.substring(1).takeWhile { it.isLetterOrDigit() }.lowercase()
    if (name !in RawHtmlTags) return null
    val after = trimmed.substring(1 + name.length)
    return name.takeIf { after.isEmpty() || after[0].isWhitespace() || after[0] == '>' }
}

private fun countRun(s: String, start: Int, ch: Char): Int {
    var i = start
    while (i < s.length && s[i] == ch) i++
    return i - start
}

private fun findClosingBackticks(s: String, from: Int, ticks: Int): Int {
    var i = from
    while (i < s.length) {
        if (s[i] == '`') {
            val run = countRun(s, i, '`')
            if (run == ticks) return i
            i += run
        } else {
            i++
        }
    }
    return -1
}

private fun isOddBackslashBefore(s: String, idx: Int): Boolean {
    var i = idx - 1
    var count = 0
    while (i >= 0 && s[i] == '\\') {
        count++
        i--
    }
    return count % 2 == 1
}

private data class TopAstGroup(
    val type: IElementType,
    val s2Start: Int,
    val s2End: Int,
    val s1Start: Int,
    val s1End: Int,
    val closed: Boolean,
)

// 在本次尾段解析结果上向前推进冻结边界：只冻结后面已有空行隔开的后续顶层块、且不跨越任何未闭合结构的顶层前缀。
internal fun advanceStablePrefix(
    prefix: StablePrefixSnapshot,
    tailS1: String,
    tailPrep: PreprocessedMarkdown,
    tailRoot: ASTNode,
    tailBlocks: List<DocumentBlock>,
    tailLinkInfos: Map<String, LinkMap.LinkInfo>,
    tailLinkDefs: Map<String, LinkDefinition>,
    options: DisplayOptions,
): StablePrefixSnapshot {
    if (tailBlocks.size < 2 || tailS1.isEmpty()) return prefix
    val safeLimitS1InTail = findFirstUnclosedConstructOffset(tailS1, options.latexEnabled)
    if (safeLimitS1InTail <= 0) return prefix

    val groups = collectTopAstGroups(tailRoot, tailPrep)
    if (groups.size < 2) return prefix

    val cutS1 = prefix.s1CutOffset
    val cutS2 = prefix.s2CutOffset

    var bestTailS1Cut = 0
    var bestTailS2Cut = 0
    var bestFrozenTailBlockCount = 0
    var bestFrozenGroupCount = 0

    for (g in 0 until groups.size - 1) {
        val current = groups[g]
        if (!current.closed) break
        val next = groups[g + 1]
        if (!canFreezeBeforeNext(current.type, next.type)) continue

        val nextS1Start = next.s1Start
        if (nextS1Start <= 0 || nextS1Start > safeLimitS1InTail || nextS1Start >= tailS1.length) break
        if (tailS1[nextS1Start - 1] != '\n') continue
        if (current.s1End > nextS1Start) continue
        val gap = tailS1.substring(current.s1End, nextS1Start)
        if (!gap.contains("\n\n") && !gap.contains("\r\n\r\n")) continue

        val mappedCut = tailPrep.s1ToS2.mapForward(SourceSpan(nextS1Start, nextS1Start), EndpointAffinity.LEADING)
        if (mappedCut.relation != SpanRelation.IDENTITY) continue
        val nextS2Start = mappedCut.span.start
        if (nextS2Start <= 0 || nextS2Start > tailPrep.s2Text.length) continue
        if (tailPrep.s1ToS2.edits.any { it.from.start < nextS1Start && it.from.end > nextS1Start }) continue

        val absCutS1 = cutS1 + nextS1Start
        var frozenCount = 0
        var straddles = false
        for (block in tailBlocks) {
            when {
                block.s1Span.end <= absCutS1 -> frozenCount++
                block.s1Span.start >= absCutS1 -> break
                else -> {
                    straddles = true
                    break
                }
            }
        }
        if (straddles || frozenCount <= 0 || frozenCount >= tailBlocks.size) continue

        bestTailS1Cut = nextS1Start
        bestTailS2Cut = nextS2Start
        bestFrozenTailBlockCount = frozenCount
        bestFrozenGroupCount = g + 1
    }

    if (bestTailS1Cut <= 0 || bestFrozenTailBlockCount <= 0) return prefix

    val newlyFrozenBlocks = tailBlocks.subList(0, bestFrozenTailBlockCount)
    val frozenFormulaCount = tailPrep.formulaS1Ends.count { it <= bestTailS1Cut }
    val newFormulas = if (frozenFormulaCount == 0) {
        prefix.formulas
    } else {
        ArrayList<String>(prefix.formulas.size + frozenFormulaCount).apply {
            addAll(prefix.formulas)
            addAll(tailPrep.formulas.subList(0, frozenFormulaCount))
        }
    }
    val newEdits = ArrayList<IntervalEdit>(prefix.s1ToS2Edits.size + tailPrep.s1ToS2.edits.size).apply {
        addAll(prefix.s1ToS2Edits)
        for (e in tailPrep.s1ToS2.edits) {
            if (e.from.end <= bestTailS1Cut && e.to.end <= bestTailS2Cut) {
                add(e.shifted(cutS1, cutS2))
            }
        }
    }
    val newLinkInfos = LinkedHashMap(prefix.linkInfos)
    val newLinkDefs = LinkedHashMap(prefix.linkDefinitions)
    for ((norm, info) in tailLinkInfos) {
        if (info.node.endOffset <= bestTailS2Cut && norm !in newLinkInfos) {
            newLinkInfos[norm] = info
            tailLinkDefs[norm]?.let { newLinkDefs[norm] = it }
        }
    }

    val allFrozenBlocks = ArrayList<DocumentBlock>(prefix.blocks.size + newlyFrozenBlocks.size).apply {
        addAll(prefix.blocks)
        addAll(newlyFrozenBlocks)
    }

    var nextTopSlotOrdinal = prefix.topSlotOrdinal + bestFrozenGroupCount
    for (block in newlyFrozenBlocks) {
        val ord = parseDocTopSlotOrdinal(block.blockId)
        if (ord >= nextTopSlotOrdinal) nextTopSlotOrdinal = ord + 1
    }

    return StablePrefixSnapshot(
        s1CutOffset = cutS1 + bestTailS1Cut,
        s2CutOffset = cutS2 + bestTailS2Cut,
        s1ToS2Edits = newEdits,
        blocks = allFrozenBlocks,
        formulas = newFormulas,
        linkInfos = newLinkInfos,
        linkDefinitions = newLinkDefs,
        codeCount = prefix.codeCount + countCodeFences(newlyFrozenBlocks),
        topSlotOrdinal = nextTopSlotOrdinal,
    )
}

internal fun parseDocTopSlotOrdinal(blockId: String): Int {
    if (blockId.length < 6 || !blockId.startsWith("doc:")) return -1
    val tag = blockId[4]
    if (tag != 'b' && tag != 'h') return -1
    var value = 0
    var digits = 0
    for (i in 5 until blockId.length) {
        val c = blockId[i]
        if (c == ':' || c == '#') break
        val d = c - '0'
        if (d !in 0..9) return -1
        value = value * 10 + d
        digits++
    }
    return if (digits > 0) value else -1
}

private fun collectTopAstGroups(root: ASTNode, prep: PreprocessedMarkdown): List<TopAstGroup> {
    val children = root.children
    val out = ArrayList<TopAstGroup>(children.size)
    var i = 0
    while (i < children.size) {
        val node = children[i]
        when (node.type) {
            MarkdownTokenTypes.EOL,
            MarkdownTokenTypes.WHITE_SPACE,
            MarkdownElementTypes.LINK_DEFINITION,
            MarkdownTokenTypes.BLOCK_QUOTE,
            -> i++
            MarkdownElementTypes.HTML_BLOCK -> {
                val endIdx = findHtmlGroupEnd(children, i, prep.s2Text)
                val endNode = children[endIdx]
                val rawGroup = prep.s2Text.substring(node.startOffset, endNode.endOffset)
                val closed = htmlContainerDelta(rawGroup) == 0 && !OpenStyleOrScript.containsMatchIn(rawGroup).let { hasOpen ->
                    hasOpen && !CloseStyleOrScript.containsMatchIn(rawGroup)
                }
                val s1Span = prep.s1ToS2.mapBackward(SourceSpan(node.startOffset, endNode.endOffset)).span
                out += TopAstGroup(node.type, node.startOffset, endNode.endOffset, s1Span.start, s1Span.end, closed)
                i = endIdx + 1
            }
            else -> {
                val closed = when (node.type) {
                    MarkdownElementTypes.CODE_FENCE -> node.children.any { it.type == MarkdownTokenTypes.CODE_FENCE_END }
                    else -> true
                }
                val s1Span = prep.s1ToS2.mapBackward(SourceSpan(node.startOffset, node.endOffset)).span
                out += TopAstGroup(node.type, node.startOffset, node.endOffset, s1Span.start, s1Span.end, closed)
                i++
            }
        }
    }
    return out
}

private fun canFreezeBeforeNext(current: IElementType, next: IElementType): Boolean = when (current) {
    MarkdownElementTypes.CODE_BLOCK -> next != MarkdownElementTypes.CODE_BLOCK
    MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST ->
        next != MarkdownElementTypes.UNORDERED_LIST &&
            next != MarkdownElementTypes.ORDERED_LIST &&
            next != MarkdownElementTypes.CODE_BLOCK
    MarkdownElementTypes.BLOCK_QUOTE -> next != MarkdownElementTypes.BLOCK_QUOTE
    else -> true
}
