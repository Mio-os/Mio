package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.roundToInt

// ── 虚拟化代码块私有尺寸（与 MarkdownCodeBlock 观感对齐） ──
private val CodeHeaderPadH = 12.dp
private val CodeHeaderPadV = 6.dp
private val CodeBodyPadH = 12.dp
private val CodeBodyPadV = 8.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 18.sp

internal val VirtualCodeTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = CodeFontSize,
    lineHeight = CodeLineHeight,
)

// 共享水平滚动状态：垂直由 LazyColumn 虚拟化，水平由所有可见行同步平移并支持惯性 Fling。
// 当滚至最左/最右边界时不再消费多余 delta，自动透传给外层 HorizontalPager 切页签。
@Stable
internal class HorizontalCodeScrollState {
    var offsetPx by mutableFloatStateOf(0f)
        private set
    var viewportWidthPx by mutableIntStateOf(0)
    var contentWidthPx by mutableIntStateOf(0)

    val maxOffsetPx: Float
        get() = (contentWidthPx - viewportWidthPx).coerceAtLeast(0).toFloat()

    val scrollableState = ScrollableState { delta ->
        val max = maxOffsetPx
        if (max <= 0f) return@ScrollableState 0f
        val prev = offsetPx
        val next = (prev + delta).coerceIn(0f, max)
        offsetPx = next
        next - prev
    }

    fun recordRowWidth(widthPx: Int) {
        if (widthPx > contentWidthPx) contentWidthPx = widthPx
    }

    fun reset() {
        offsetPx = 0f
        contentWidthPx = 0
    }
}

@Composable
internal fun rememberHorizontalCodeScrollState(vararg keys: Any?): HorizontalCodeScrollState =
    remember(*keys) { HorizontalCodeScrollState() }

// 将单行内容以无限宽度测量（绝不强制折行），并按共享水平偏移平移。
internal fun Modifier.virtualHorizontalSlide(scroll: HorizontalCodeScrollState): Modifier =
    this.layout { measurable, constraints ->
        val unconstrained = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
        val placeable = measurable.measure(unconstrained)
        scroll.recordRowWidth(placeable.width)
        val boxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
        layout(boxWidth, placeable.height) {
            placeable.placeRelative(x = -scroll.offsetPx.roundToInt(), y = 0)
        }
    }

// 统一虚拟化代码块卡片：圆角 CodeBlock 质感底板 + 顶栏标签/操作 + 双向滚动虚拟化列表。
@Composable
internal fun VirtualCodeBlockCard(
    badge: String,
    hScroll: HorizontalCodeScrollState,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    headerActions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, null)
    val cacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.5f, behindFraction = 0.2f) }
    Column(
        modifier = modifier
            .clip(shape)
            .surface(style, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodeHeaderPadH, vertical = CodeHeaderPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.textColors.secondary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CodeHeaderPadV),
                content = headerActions,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { hScroll.viewportWidthPx = it.width }
                    .scrollable(
                        state = hScroll.scrollableState,
                        orientation = Orientation.Horizontal,
                        reverseDirection = true,
                    ),
            ) {
                LazyColumn(
                    state = listState,
                    cacheWindow = cacheWindow,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = CodeBodyPadV),
                    content = content,
                )
            }
        }
    }
}

// 单行原文（SSE/JSON/纯文本）轻量级 O(n) 语法高亮：单行不折行，超长截尾并可点开弹层看全文。
@Composable
internal fun HighlightedRawLine(
    line: String,
    hScroll: HorizontalCodeScrollState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.codeHighlightColors
    val display = remember(line, colors) {
        val clipped = if (line.length > SingleLineRenderMaxChars) {
            line.substring(0, SingleLineRenderMaxChars) + "…"
        } else {
            line
        }
        highlightRawLine(clipped, colors)
    }
    Text(
        text = display,
        style = VirtualCodeTextStyle,
        softWrap = false,
        maxLines = 1,
        modifier = modifier
            .fillMaxWidth()
            .virtualHorizontalSlide(hScroll)
            .padding(horizontal = CodeBodyPadH),
    )
}

internal fun highlightRawLine(line: String, colors: CodeHighlightColors): AnnotatedString = buildAnnotatedString {
    if (line.isEmpty()) return@buildAnnotatedString
    // SSE 注释行
    if (line.startsWith(":")) {
        withStyle(SpanStyle(color = colors.comment)) { append(line) }
        return@buildAnnotatedString
    }
    // SSE 字段前缀（data: / event: / id: / retry:）
    val ssePrefix = when {
        line.startsWith("data:") -> "data:"
        line.startsWith("event:") -> "event:"
        line.startsWith("id:") -> "id:"
        line.startsWith("retry:") -> "retry:"
        else -> null
    }
    var pos = 0
    if (ssePrefix != null) {
        withStyle(SpanStyle(color = colors.keyword)) { append(ssePrefix) }
        pos = ssePrefix.length
        if (pos < line.length && line[pos] == ' ') {
            append(' ')
            pos++
        }
        if (ssePrefix != "data:") {
            withStyle(SpanStyle(color = colors.string)) { append(line, pos, line.length) }
            return@buildAnnotatedString
        }
    }
    appendJsonTokens(line, pos, colors)
}

// 轻量级单行 JSON token 着色（O(n) 无回溯），对非 JSON 文本自动落回 fallback 颜色。
private fun AnnotatedString.Builder.appendJsonTokens(
    line: String,
    start: Int,
    colors: CodeHighlightColors,
) {
    val len = line.length
    var i = start
    while (i < len) {
        val ch = line[i]
        when {
            ch == '"' -> {
                val end = scanJsonStringEnd(line, i)
                var look = end
                while (look < len && line[look] == ' ') look++
                val color = if (look < len && line[look] == ':') colors.property else colors.string
                withStyle(SpanStyle(color = color)) { append(line, i, end) }
                i = end
            }
            ch == '{' || ch == '}' || ch == '[' || ch == ']' || ch == ':' || ch == ',' -> {
                withStyle(SpanStyle(color = colors.punctuation)) { append(ch) }
                i++
            }
            ch.isDigit() || (ch == '-' && i + 1 < len && line[i + 1].isDigit()) -> {
                var end = i + 1
                while (end < len && line[end] in "0123456789.eE+-") end++
                withStyle(SpanStyle(color = colors.number)) { append(line, i, end) }
                i = end
            }
            line.startsWith("true", i) && isWordBoundary(line, i + 4) -> {
                withStyle(SpanStyle(color = colors.boolean)) { append("true") }
                i += 4
            }
            line.startsWith("false", i) && isWordBoundary(line, i + 5) -> {
                withStyle(SpanStyle(color = colors.boolean)) { append("false") }
                i += 5
            }
            line.startsWith("null", i) && isWordBoundary(line, i + 4) -> {
                withStyle(SpanStyle(color = colors.keyword)) { append("null") }
                i += 4
            }
            else -> {
                val plainStart = i
                i++
                while (i < len && line[i] !in "\"{}[]:,-0123456789tfn") i++
                withStyle(SpanStyle(color = colors.fallback)) { append(line, plainStart, i) }
            }
        }
    }
}

private fun scanJsonStringEnd(line: String, openQuote: Int): Int {
    var i = openQuote + 1
    val len = line.length
    while (i < len) {
        when (line[i]) {
            '\\' -> i += 2
            '"' -> return i + 1
            else -> i++
        }
    }
    return len
}

private fun isWordBoundary(line: String, index: Int): Boolean =
    index >= line.length || (!line[index].isLetterOrDigit() && line[index] != '_')
