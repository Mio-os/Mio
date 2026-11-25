package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.feature.chat.message.inlineSelectionText
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionSpan
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.rememberDocumentReadText
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.parts.reasoningBlockTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil

// 代码块按固定行数冻结已稳定前缀（对齐 ui-rules §3.9.3 与 ReasoningText）：
// 稳定块保持独立显示列表（placeRelativeWithLayer），流式增长只重排/重绘活动尾块。
internal const val CodeBlockChunkLines = 16

internal data class CodeLineSpan(
    val start: Int,
    val end: Int,
    val startLine: Int,
)

@Immutable
internal data class HighlightedCodeChunk(
    val startLine: Int,
    val text: AnnotatedString,
)

internal fun splitCodeLineSpans(code: String, chunkLines: Int = CodeBlockChunkLines): List<CodeLineSpan> {
    if (code.isEmpty()) return listOf(CodeLineSpan(0, 0, 0))
    val out = ArrayList<CodeLineSpan>(4)
    var chunkStart = 0
    var startLine = 0
    var linesInChunk = 0
    for (i in code.indices) {
        if (code[i] == '\n') {
            linesInChunk++
            if (linesInChunk == chunkLines) {
                out += CodeLineSpan(chunkStart, i, startLine)
                chunkStart = i + 1
                startLine += chunkLines
                linesInChunk = 0
            }
        }
    }
    out += CodeLineSpan(chunkStart, code.length, startLine)
    return out
}

internal class StickyChunkedHighlight {
    private var code: String? = null
    private var language: String? = null
    private var colors: CodeHighlightColors? = null
    private var spans: List<CodeLineSpan> = emptyList()
    private var chunks: List<HighlightedCodeChunk> = emptyList()
    private var finalized = false
    private var fullHighlighted: AnnotatedString? = null

    fun cachedFinalized(code: String, language: String, colors: CodeHighlightColors): AnnotatedString? =
        fullHighlighted.takeIf { finalized && this.code == code && this.language == language && this.colors == colors }

    fun recordFinalized(
        code: String,
        language: String,
        colors: CodeHighlightColors,
        highlighted: AnnotatedString,
    ): List<HighlightedCodeChunk> {
        val nextSpans = splitCodeLineSpans(code)
        val sameStyle = this.language == language && this.colors == colors
        val nextChunks = sliceHighlighted(highlighted, nextSpans, if (sameStyle) this.chunks else null)
        this.code = code
        this.language = language
        this.colors = colors
        this.spans = nextSpans
        this.chunks = nextChunks
        this.finalized = true
        this.fullHighlighted = highlighted
        return nextChunks
    }

    fun continued(code: String, language: String, colors: CodeHighlightColors): List<HighlightedCodeChunk> {
        if (this.code == code && this.language == language && this.colors == colors && this.chunks.isNotEmpty()) {
            return this.chunks
        }
        val nextSpans = splitCodeLineSpans(code)
        val prevCode = this.code
        val nextChunks = if (
            prevCode != null &&
            this.language == language &&
            this.colors == colors &&
            this.spans.isNotEmpty() &&
            code.startsWith(prevCode)
        ) {
            extendChunks(code, nextSpans, this.spans, this.chunks)
        } else {
            nextSpans.map { HighlightedCodeChunk(it.startLine, AnnotatedString(code.substring(it.start, it.end))) }
        }
        this.code = code
        this.language = language
        this.colors = colors
        this.spans = nextSpans
        this.chunks = nextChunks
        this.finalized = false
        this.fullHighlighted = null
        return nextChunks
    }

    private fun extendChunks(
        code: String,
        nextSpans: List<CodeLineSpan>,
        oldSpans: List<CodeLineSpan>,
        oldChunks: List<HighlightedCodeChunk>,
    ): List<HighlightedCodeChunk> {
        val oldTailIndex = oldSpans.lastIndex
        val oldTailSpan = oldSpans[oldTailIndex]
        val oldTailLen = oldTailSpan.end - oldTailSpan.start
        val out = ArrayList<HighlightedCodeChunk>(nextSpans.size)
        for (i in nextSpans.indices) {
            val span = nextSpans[i]
            val chunk = when {
                i < oldTailIndex -> oldChunks[i]
                i == oldTailIndex -> {
                    val newLen = span.end - span.start
                    if (newLen == oldTailLen) {
                        oldChunks[i]
                    } else {
                        val merged = buildAnnotatedString {
                            append(oldChunks[i].text)
                            append(code.substring(span.start + oldTailLen, span.end))
                        }
                        HighlightedCodeChunk(span.startLine, merged)
                    }
                }
                else -> HighlightedCodeChunk(span.startLine, AnnotatedString(code.substring(span.start, span.end)))
            }
            out += chunk
        }
        return out
    }

    private fun sliceHighlighted(
        highlighted: AnnotatedString,
        spans: List<CodeLineSpan>,
        previous: List<HighlightedCodeChunk>?,
    ): List<HighlightedCodeChunk> = List(spans.size) { i ->
        val span = spans[i]
        val sliced = highlighted.subSequence(span.start, span.end)
        val old = previous?.getOrNull(i)
        if (old != null && old.startLine == span.startLine && old.text == sliced) old
        else HighlightedCodeChunk(span.startLine, sliced)
    }
}

@Composable
internal fun rememberChunkedHighlightedCode(
    code: String,
    language: String,
    colors: CodeHighlightColors,
    cacheResult: Boolean,
): State<List<HighlightedCodeChunk>> {
    val sticky = remember { StickyChunkedHighlight() }
    val state = remember(code, language, colors) {
        val cached = HighlightCache.get(code, language, colors)
        val initial = if (cached != null) {
            sticky.recordFinalized(code, language, colors, cached)
        } else {
            sticky.continued(code, language, colors)
        }
        mutableStateOf(initial)
    }
    val lastTokenizeAt = remember { mutableLongStateOf(0L) }
    LaunchedEffect(code, language, colors, cacheResult) {
        if (code.isEmpty() || code.length > MaxHighlightChars || !supportsCodeHighlight(language)) return@LaunchedEffect
        sticky.cachedFinalized(code, language, colors)?.let { ready ->
            if (cacheResult) HighlightCache.put(code, language, colors, ready)
            return@LaunchedEffect
        }
        HighlightCache.get(code, language, colors)?.let { cached ->
            state.value = sticky.recordFinalized(code, language, colors, cached)
            return@LaunchedEffect
        }
        val sinceTokenizeMs = (System.nanoTime() - lastTokenizeAt.longValue) / 1_000_000
        if (sinceTokenizeMs < HighlightPeriodMs) delay(HighlightSettleMs)
        val built = withContext(Dispatchers.Default) { buildHighlightedString(code, language, colors) }
        lastTokenizeAt.longValue = System.nanoTime()
        if (cacheResult) HighlightCache.put(code, language, colors, built)
        state.value = sticky.recordFinalized(code, language, colors, built)
    }
    return state
}

@Composable
internal fun CodeBlockChunkColumn(
    chunks: List<HighlightedCodeChunk>,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val sourceSpan = LocalCanonicalSelectionSpan.current
    Layout(
        modifier = modifier,
        content = {
            var sourceOffset = 0
            chunks.forEach { chunk ->
                val chunkSpan = sourceSpan?.let { SourceSpan(it.start + sourceOffset, it.start + sourceOffset + chunk.text.length) }
                sourceOffset += chunk.text.length + 1
                key(chunk.startLine) {
                    CompositionLocalProvider(LocalCanonicalSelectionSpan provides chunkSpan) {
                        CodeChunkText(chunk.text, fontSize, lineHeight, color)
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val lineHeightPx = ceil(lineHeight.toPx()).toInt()
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val children = measurables.map { it.measure(childConstraints) }
        val tops = IntArray(children.size)
        var height = 0
        var maxWidth = 0
        var previousBaseline: Int? = null
        for ((index, child) in children.withIndex()) {
            val top = reasoningBlockTop(previousBaseline, child[FirstBaseline], lineHeightPx, height)
            tops[index] = top
            height = maxOf(height, top + child.height)
            maxWidth = maxOf(maxWidth, child.width)
            previousBaseline = child[LastBaseline].takeUnless { it == Int.MIN_VALUE }?.let { top + it }
        }
        layout(
            width = maxWidth.coerceIn(constraints.minWidth, constraints.maxWidth),
            height = height.coerceIn(constraints.minHeight, constraints.maxHeight),
        ) {
            children.forEachIndexed { index, child ->
                if (index < children.lastIndex) {
                    child.placeRelativeWithLayer(0, tops[index])
                } else {
                    child.placeRelative(0, tops[index])
                }
            }
        }
    }
}

@Composable
private fun CodeChunkText(
    text: AnnotatedString,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    color: Color,
) {
    val selection = inlineSelectionText(text)
    val drawText = selection?.text ?: text
    val drawStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = fontSize, lineHeight = lineHeight, color = color)
    val read = rememberDocumentReadText(LocalCanonicalSelectionDocument.current, LocalCanonicalSelectionSpan.current, drawText, drawStyle)
    Text(
        text = drawText,
        style = drawStyle,
        modifier = (selection?.modifier ?: Modifier).then(read?.modifier ?: Modifier),
        onTextLayout = { result -> selection?.onTextLayout?.invoke(result); read?.onTextLayout?.invoke(result) },
    )
}
