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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.format.codeSpanStyleFor
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.highlight.CodeHighlighter
import com.mine.mio.core.highlight.HighlightToken
import kotlin.math.roundToInt

// ── 虚拟化代码块私有尺寸（与 MarkdownCodeBlock 观感对齐） ──
private val CodeHeaderPadH = 12.dp
private val CodeHeaderPadV = 6.dp
private val CodeBodyPadH = 12.dp
private val CodeBodyPadV = 8.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 18.sp

internal val VirtualCodeTextStyle: TextStyle
    @Composable
    @ReadOnlyComposable
    get() = TextStyle(
        fontFamily = MaterialTheme.mioCodeFontFamily,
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
            .surface(style, shape)
            .clip(shape),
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
                fontFamily = MaterialTheme.mioCodeFontFamily,
                color = MaterialTheme.textColors.secondary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CodeHeaderPadV),
                content = headerActions,
            )
        }
        MioDivider(color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.35f))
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

// 单行原文（SSE/JSON/纯文本）语法高亮：复用统一 client:highlight("sse") 行级引擎与共享色板，单行不折行。
private val netCaptureHighlighter by lazy { CodeHighlighter() }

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
        color = colors.fallback,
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
    for (token in netCaptureHighlighter.highlightLine(line, "sse").tokens) {
        when (token) {
            is HighlightToken.Plain -> append(token.content)
            is HighlightToken.Styled -> withStyle(codeSpanStyleFor(token.type, colors)) {
                append(token.content)
            }
        }
    }
}
