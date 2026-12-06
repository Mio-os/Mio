package com.mine.mio.core.workenv.filecore

// 精确替换补丁器（workenv_edit_file 的语义核心）：
// 三级匹配阶梯（严格优先，按序降级）：逐字精确 → 换行符归一化（保留原 CRLF/LF）→ 行尾空白容错；
// 任一命中层级匹配数 ≠1 且未开 replace_all 时拒绝并报数，成功时返回起始行号与精简 diff 预览。
object EditPatcher {

    enum class MatchKind {
        EXACT,
        CRLF_NORMALIZED,
        TRAILING_WHITESPACE,
    }

    data class EditResult(
        val newText: String,
        val replacements: Int,
        val firstChangedLine: Int,
        val diffPreview: String,
        val matchKind: MatchKind,
    )

    data class EditOp(
        val oldText: String,
        val newText: String,
        val replaceAll: Boolean = false,
    )

    data class BatchEditResult(
        val newText: String,
        val editCount: Int,
        val totalReplacements: Int,
        val firstChangedLine: Int,
        val diffPreview: String,
        val matchKinds: Set<MatchKind>,
    )

    // 原子多处编辑：在内存中按序应用全部 edits，任一项失败立即抛 WorkEnvFileException（零落盘副作用）。
    fun applyBatchDetailed(text: String, edits: List<EditOp>): BatchEditResult {
        if (edits.isEmpty()) throw WorkEnvFileException("edits 不能为空数组")
        var current = text
        var totalReplacements = 0
        var firstLine = Int.MAX_VALUE
        val kinds = linkedSetOf<MatchKind>()
        edits.forEachIndexed { index, op ->
            val step = try {
                applyDetailed(current, op.oldText, op.newText, op.replaceAll)
            } catch (e: WorkEnvFileException) {
                throw WorkEnvFileException("第 ${index + 1} 项编辑失败（本次所有修改均已回滚）：${e.message}")
            }
            current = step.newText
            totalReplacements += step.replacements
            if (step.firstChangedLine < firstLine) firstLine = step.firstChangedLine
            kinds += step.matchKind
        }
        val (overallFirstLine, preview) = buildDiffPreview(text, current)
        return BatchEditResult(
            newText = current,
            editCount = edits.size,
            totalReplacements = totalReplacements,
            firstChangedLine = if (firstLine == Int.MAX_VALUE) overallFirstLine else overallFirstLine,
            diffPreview = preview,
            matchKinds = kinds,
        )
    }

    // 统计逐字出现次数（不重叠，从左到右）
    fun countMatches(text: String, oldText: String): Int {
        if (oldText.isEmpty()) return 0
        var count = 0
        var index = text.indexOf(oldText)
        while (index >= 0) {
            count++
            index = text.indexOf(oldText, index + oldText.length)
        }
        return count
    }

    // 应用替换，返回新全文；old_text 为空 / 0 匹配 / 多匹配且未开 replaceAll 抛 WorkEnvFileException（消息含匹配数）
    fun apply(text: String, oldText: String, newText: String, replaceAll: Boolean): String =
        applyDetailed(text, oldText, newText, replaceAll).newText

    // 应用替换并返回完整结果（新全文、替换次数、起始行号、精简 diff 预览与命中层级）
    fun applyDetailed(text: String, oldText: String, newText: String, replaceAll: Boolean): EditResult {
        if (oldText.isEmpty()) throw WorkEnvFileException("old_text 不能为空（整文件覆盖请用 write_file）")

        // Tier 1：逐字精确匹配
        val exactCount = countMatches(text, oldText)
        if (exactCount > 1 && !replaceAll) {
            throw WorkEnvFileException("old_text 匹配到 $exactCount 处：请补充上下文使其唯一，或使用 replace_all=true 全部替换")
        }
        if (exactCount >= 1) {
            val patched = if (replaceAll) text.replace(oldText, newText) else text.replaceFirst(oldText, newText)
            return buildResult(text, patched, if (replaceAll) exactCount else 1, MatchKind.EXACT)
        }

        val usesCrlf = text.contains("\r\n")
        val normText = text.replace("\r\n", "\n")
        val normOld = oldText.replace("\r\n", "\n")
        val normNew = newText.replace("\r\n", "\n")

        // Tier 2：CRLF 换行符归一化匹配（写回时保留原文件换行风格）
        val normCount = countMatches(normText, normOld)
        if (normCount > 1 && !replaceAll) {
            throw WorkEnvFileException("old_text 匹配到 $normCount 处（忽略换行符差异后）：请补充上下文使其唯一，或使用 replace_all=true 全部替换")
        }
        if (normCount >= 1) {
            val normPatched = if (replaceAll) normText.replace(normOld, normNew) else normText.replaceFirst(normOld, normNew)
            val patched = if (usesCrlf) normPatched.replace("\n", "\r\n") else normPatched
            return buildResult(text, patched, if (replaceAll) normCount else 1, MatchKind.CRLF_NORMALIZED)
        }

        // Tier 3：行尾空白容错匹配（忽略每行末尾空格与制表符，仍严守唯一性）
        val spans = findTrailingWhitespaceMatches(normText, normOld)
        if (spans.size > 1 && !replaceAll) {
            throw WorkEnvFileException("old_text 匹配到 ${spans.size} 处（忽略行尾空白后）：请补充上下文使其唯一，或使用 replace_all=true 全部替换")
        }
        if (spans.isNotEmpty()) {
            val chosen = if (replaceAll) spans else listOf(spans.first())
            val normPatched = replaceSpans(normText, chosen, normNew)
            val patched = if (usesCrlf) normPatched.replace("\n", "\r\n") else normPatched
            return buildResult(text, patched, chosen.size, MatchKind.TRAILING_WHITESPACE)
        }

        throw WorkEnvFileException("old_text 在文件中没有匹配（须逐字一致，含空白与换行）")
    }

    private data class LineSpan(val start: Int, val contentEnd: Int, val fullEnd: Int)

    private fun indexLines(text: String): List<LineSpan> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<LineSpan>()
        var lineStart = 0
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') {
                result += LineSpan(lineStart, i, i + 1)
                lineStart = i + 1
            }
            i++
        }
        if (lineStart < text.length) {
            result += LineSpan(lineStart, text.length, text.length)
        }
        return result
    }

    private fun findTrailingWhitespaceMatches(normText: String, normOld: String): List<IntRange> {
        val lines = indexLines(normText)
        if (lines.isEmpty()) return emptyList()
        val oldEndsWithNl = normOld.endsWith('\n')
        val oldBody = if (oldEndsWithNl) normOld.dropLast(1) else normOld
        val oldParts = oldBody.split('\n').map { it.trimEnd(' ', '\t') }
        val count = oldParts.size
        if (count == 0 || count > lines.size) return emptyList()

        val hits = mutableListOf<IntRange>()
        var i = 0
        while (i <= lines.size - count) {
            var matched = true
            for (k in 0 until count) {
                val span = lines[i + k]
                val lineTrimmed = normText.substring(span.start, span.contentEnd).trimEnd(' ', '\t')
                if (lineTrimmed != oldParts[k]) {
                    matched = false
                    break
                }
            }
            if (matched) {
                val last = lines[i + count - 1]
                if (!oldEndsWithNl || last.fullEnd > last.contentEnd) {
                    val endOffset = if (oldEndsWithNl) last.fullEnd else last.contentEnd
                    hits += lines[i].start until endOffset
                    i += count
                    continue
                }
            }
            i++
        }
        return hits
    }

    private fun replaceSpans(text: String, spans: List<IntRange>, replacement: String): String {
        val sb = StringBuilder(text.length)
        var cursor = 0
        for (span in spans) {
            sb.append(text, cursor, span.first)
            sb.append(replacement)
            cursor = span.last + 1
        }
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun buildResult(before: String, after: String, replacements: Int, kind: MatchKind): EditResult {
        val (firstLine, preview) = buildDiffPreview(before, after)
        return EditResult(
            newText = after,
            replacements = replacements,
            firstChangedLine = firstLine,
            diffPreview = preview,
            matchKind = kind,
        )
    }

    private fun buildDiffPreview(before: String, after: String): Pair<Int, String> {
        val beforeLines = splitForDiff(before)
        val afterLines = splitForDiff(after)
        var prefix = 0
        val minLen = minOf(beforeLines.size, afterLines.size)
        while (prefix < minLen && beforeLines[prefix] == afterLines[prefix]) prefix++
        if (prefix == beforeLines.size && prefix == afterLines.size) {
            return 1 to "（内容无变化）"
        }

        var suffix = 0
        val maxSuffix = minLen - prefix
        while (suffix < maxSuffix &&
            beforeLines[beforeLines.lastIndex - suffix] == afterLines[afterLines.lastIndex - suffix]
        ) {
            suffix++
        }

        val firstLine = prefix + 1
        val removed = beforeLines.subList(prefix, beforeLines.size - suffix)
        val added = afterLines.subList(prefix, afterLines.size - suffix)
        val ctxBeforeStart = (prefix - DIFF_CONTEXT_LINES).coerceAtLeast(0)
        val ctxAfterStart = beforeLines.size - suffix
        val ctxAfterEnd = minOf(beforeLines.size, ctxAfterStart + DIFF_CONTEXT_LINES)

        val out = mutableListOf("@@ L$firstLine @@")
        for (i in ctxBeforeStart until prefix) out += "  ${beforeLines[i]}"

        var emitted = 0
        var truncated = false
        for (line in removed) {
            if (emitted >= MAX_DIFF_BODY_LINES) {
                truncated = true
                break
            }
            out += "- $line"
            emitted++
        }
        for (line in added) {
            if (emitted >= MAX_DIFF_BODY_LINES) {
                truncated = true
                break
            }
            out += "+ $line"
            emitted++
        }
        if (truncated) {
            out += "...（共 -${removed.size} / +${added.size} 行变更，已省略其余差异）"
        }
        for (i in ctxAfterStart until ctxAfterEnd) out += "  ${beforeLines[i]}"
        return firstLine to out.joinToString("\n")
    }

    private fun splitForDiff(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n")
        val body = if (normalized.endsWith('\n')) normalized.dropLast(1) else normalized
        return body.split('\n')
    }

    private const val DIFF_CONTEXT_LINES = 2
    private const val MAX_DIFF_BODY_LINES = 16
}
