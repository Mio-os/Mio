package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.designsystem.format.codeSpanStyleFor
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.highlight.CodeHighlighter
import com.mine.mio.core.highlight.HighlightToken
import com.mine.mio.core.highlight.HighlightedCodeLines
import kotlinx.coroutines.withContext

// 高亮引擎单例（不走 Koin；引擎无共享可变状态，并发共用安全）。
internal val sharedCodeHighlighter by lazy { CodeHighlighter() }

// 代码块冻结行组大小：每 8 行组成一个独立渲染组；流式追加时前序已冻结组对象引用不变（===），
// 仅重建最后 1~8 行的活动尾组，彻底消除每帧全量 StaticLayout 重排。
internal const val CodeLineGroupSize = 8

// 单个行组的稳定着色载体：相等性以内容为准，冻结组直接复用旧实例引用（零分配、零重组）。
internal data class HighlightedLineGroup(
    val startLine: Int,
    val endLineExclusive: Int,
    val text: AnnotatedString,
)

// 将行级高亮快照增量映射为冻结行组列表：
// 若某组内每一行的 token 列表与上一帧为同一引用（===）且色板未变，直接复用旧 HighlightedLineGroup。
internal fun updateHighlightedLineGroups(
    previousGroups: List<HighlightedLineGroup>?,
    previousLines: HighlightedCodeLines?,
    lines: HighlightedCodeLines,
    colors: CodeHighlightColors,
    previousColors: CodeHighlightColors?,
): List<HighlightedLineGroup> {
    val total = lines.lineCount
    if (total == 0) return emptyList()

    val groupCount = (total + CodeLineGroupSize - 1) / CodeLineGroupSize
    val canReuse = previousGroups != null && previousLines != null && previousColors == colors
    val out = ArrayList<HighlightedLineGroup>(groupCount)

    var groupIndex = 0
    var start = 0
    while (start < total) {
        val end = minOf(start + CodeLineGroupSize, total)
        val prevGroup = if (canReuse && groupIndex < previousGroups.size) previousGroups[groupIndex] else null
        if (prevGroup != null &&
            prevGroup.startLine == start &&
            prevGroup.endLineExclusive == end &&
            areGroupTokensUnchanged(previousLines!!, lines, start, end)
        ) {
            out.add(prevGroup)
        } else {
            out.add(
                HighlightedLineGroup(
                    startLine = start,
                    endLineExclusive = end,
                    text = buildLineAnnotatedString(lines, start, end, colors),
                ),
            )
        }
        start = end
        groupIndex++
    }
    return out
}

private fun areGroupTokensUnchanged(
    previous: HighlightedCodeLines,
    current: HighlightedCodeLines,
    start: Int,
    endExclusive: Int,
): Boolean {
    if (endExclusive > previous.lineCount) return false
    for (i in start until endExclusive) {
        if (previous.tokensByLine[i] !== current.tokensByLine[i]) return false
    }
    return true
}

// 组合内持有上一帧行组引用，按 (lines, colors) 增量更新冻结行组。
@Composable
internal fun rememberHighlightedLineGroups(
    lines: HighlightedCodeLines,
    colors: CodeHighlightColors,
): List<HighlightedLineGroup> {
    val holder = remember { LineGroupHolder() }
    return remember(lines, colors) {
        val updated = updateHighlightedLineGroups(
            previousGroups = holder.groups,
            previousLines = holder.lines,
            lines = lines,
            colors = colors,
            previousColors = holder.colors,
        )
        holder.lines = lines
        holder.colors = colors
        holder.groups = updated
        updated
    }
}

private class LineGroupHolder {
    var lines: HighlightedCodeLines? = null
    var colors: CodeHighlightColors? = null
    var groups: List<HighlightedLineGroup>? = null
}

// 从行级词法快照构建 [startLine, endLineExclusive) 区间的 AnnotatedString（共享零分配色板）。
internal fun buildLineAnnotatedString(
    lines: HighlightedCodeLines,
    startLine: Int,
    endLineExclusive: Int,
    colors: CodeHighlightColors,
): AnnotatedString = buildAnnotatedString {
    val safeStart = startLine.coerceIn(0, lines.lineCount)
    val safeEnd = endLineExclusive.coerceIn(safeStart, lines.lineCount)
    for (idx in safeStart until safeEnd) {
        if (idx > safeStart) append('\n')
        appendLineTokens(lines.tokensByLine[idx], colors)
    }
}

// 从单行词法快照切出字符子区间 [sliceStart, sliceEnd) 的着色文本（供全屏查看器超长单行折段使用）。
internal fun buildLineSliceAnnotatedString(
    lines: HighlightedCodeLines,
    lineIndex: Int,
    sliceStart: Int,
    sliceEnd: Int,
    colors: CodeHighlightColors,
): AnnotatedString = buildAnnotatedString {
    if (lineIndex !in 0 until lines.lineCount || sliceEnd <= sliceStart) return@buildAnnotatedString
    var cursor = 0
    for (token in lines.tokensByLine[lineIndex]) {
        val content = token.content
        val tokenEnd = cursor + content.length
        if (tokenEnd > sliceStart && cursor < sliceEnd) {
            val from = maxOf(0, sliceStart - cursor)
            val to = minOf(content.length, sliceEnd - cursor)
            val part = if (from == 0 && to == content.length) content else content.substring(from, to)
            when (token) {
                is HighlightToken.Plain -> append(part)
                is HighlightToken.Styled -> withStyle(codeSpanStyleFor(token.type, colors)) { append(part) }
            }
        }
        cursor = tokenEnd
        if (cursor >= sliceEnd) break
    }
}

private fun AnnotatedString.Builder.appendLineTokens(
    tokens: List<HighlightToken>,
    colors: CodeHighlightColors,
) {
    for (token in tokens) {
        when (token) {
            is HighlightToken.Plain -> append(token.content)
            is HighlightToken.Styled -> withStyle(codeSpanStyleFor(token.type, colors)) {
                append(token.content)
            }
        }
    }
}

// 整段源码按行级状态机着色为单份 AnnotatedString（供单测与缓存预热共用）。
internal fun buildHighlightedString(
    code: String,
    language: String,
    colors: CodeHighlightColors,
): AnnotatedString {
    if (code.isEmpty()) return AnnotatedString("")
    val lines = sharedCodeHighlighter.highlightLines(code, language)
    return buildLineAnnotatedString(lines, 0, lines.lineCount, colors)
}

internal suspend fun prepareHighlighted(
    code: String,
    language: String,
    colors: CodeHighlightColors,
    cacheable: Boolean,
): AnnotatedString = if (cacheable) {
    HighlightCache.prepare(code, language, colors) {
        buildHighlightedString(code, language, colors)
    }
} else {
    withContext(ContentPreparationDispatcher) { buildHighlightedString(code, language, colors) }
}

// 单轨直出兼容入口（短文本首帧同步着色零闪烁，超长全文异步计算并经 HighlightCache 复用）。
internal const val SyncHighlightMaxChars = 8_000

@Composable
internal fun rememberHighlightedAsync(
    code: String,
    language: String,
    colors: CodeHighlightColors,
    cacheable: Boolean = LocalCacheableContent.current,
): State<AnnotatedString> {
    val state = remember(code, language, colors, cacheable) {
        val initial = when {
            code.isEmpty() -> AnnotatedString("")
            else -> HighlightCache.get(code, language, colors) ?: if (code.length <= SyncHighlightMaxChars) {
                buildHighlightedString(code, language, colors).also {
                    if (cacheable) HighlightCache.put(code, language, colors, it)
                }
            } else {
                AnnotatedString(code)
            }
        }
        mutableStateOf(initial)
    }
    LaunchedEffect(code, language, colors, cacheable) {
        if (code.isEmpty() || code.length <= SyncHighlightMaxChars) return@LaunchedEffect
        HighlightCache.get(code, language, colors)?.let {
            state.value = it
            return@LaunchedEffect
        }
        state.value = prepareHighlighted(code, language, colors, cacheable)
    }
    return state
}
