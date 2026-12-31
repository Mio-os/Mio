package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import kotlin.math.ceil
import kotlin.math.roundToInt

private class TextLayoutSlot { var value = StableTextLayout.empty }

/**
 * 轻重分流文本入口：
 * - 短文本（<= 2,048 字，覆盖 99% 段落/标题/列表项/引用）直出普通单 Text，零 BoxWithConstraints 子组合、
 *   零独立 TextMeasurer、零自定义 Layout 与多余 RenderNode 隔离层；
 * - 超长文本（> 2,048 字）启用分段冻结（StableTextLayout），尾段增长时不重排前序稳定段。
 */
@Composable
internal fun StableText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    fonts: CustomTextFonts = CustomTextFonts.System,
    overflow: TextOverflow = TextOverflow.Visible,
    cacheable: Boolean = LocalCacheableContent.current,
) {
    // 冻结短块（cacheable && <= 2,048 字，占 99.9%+ 历史与已闭合块）直走轻量 ShortTextContent；
    // 仅当前唯一活动尾块（!cacheable）或已跨过 2,048 字的超长单段单调锁在分段冻结路径，
    // 绝不在流式增长中途跨 2048 阈值切分支，杜绝 BoxWithConstraints 子组合切换引发的单帧跳高与字符回退。
    val segmented = remember { BooleanRef(!cacheable || text.length > StableTextLayout.Lookahead) }
    if (!segmented.value && (!cacheable || text.length > StableTextLayout.Lookahead)) {
        segmented.value = true
    }
    // 已定稿短块绝不会再增长跨过 2048 阈值，免去多余外层 Box 节点，把每条长气泡的 LayoutNode 数量直接减半。
    if (!segmented.value && cacheable) {
        ShortTextContent(text, style, modifier, textAlign, overflow, inlineContent, fonts, cacheable)
        return
    }
    // 保持外层 modifier（含 animateContentSize / 坐标回执）跨轻重切换不卸载，避免超过 2048 字切换时弹簧复位跳高。
    Box(modifier) {
        if (!segmented.value) {
            ShortTextContent(text, style, Modifier, textAlign, overflow, inlineContent, fonts, cacheable)
        } else {
            SegmentedStableText(text, style, textAlign, overflow, inlineContent, fonts, cacheable)
        }
    }
}

@Composable
private fun SegmentedStableText(
    text: AnnotatedString,
    style: TextStyle,
    textAlign: TextAlign?,
    overflow: TextOverflow,
    inlineContent: Map<String, InlineTextContent>,
    fonts: CustomTextFonts,
    cacheable: Boolean,
) {
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val placeholderSizes = remember(inlineContent) { inlineContent.mapValues { it.value.placeholder } }
    BoxWithConstraints {
        val width = constraints.maxWidth
        val slot = remember(style, width, measurer, fonts, textAlign, placeholderSizes) { TextLayoutSlot() }
        val model = remember(text, slot, inlineContent, cacheable) {
            slot.value.extend(
                text = text,
                measurer = measurer,
                style = style.copy(textAlign = textAlign ?: style.textAlign),
                width = width,
                inlineContent = inlineContent,
                fonts = fonts,
                cacheable = cacheable,
            )
        }
        SideEffect { slot.value = model }
        val pieces = remember(model) { model.sealed + model.tail }
        Layout(content = {
            pieces.forEach { block ->
                key(block.start) {
                    val pieceCacheable = block !== model.tail || cacheable
                    val ids = remember(block.text) { block.text.getStringAnnotations(0, block.text.length).map { it.item }.toSet() }
                    val localInline = remember(ids, inlineContent) { if (ids.isEmpty()) emptyMap() else inlineContent.filterKeys { it in ids } }
                    StableTextPieceContent(block, style, textAlign, overflow, localInline, fonts, pieceCacheable)
                }
            }
        }) { measurables, constraints ->
            val children = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
            val tops = IntArray(children.size)
            var bottom = 0
            var previousBaseline: Int? = null
            val defaultStep = if (style.lineHeight.isSpecified) ceil(style.lineHeight.toPx()).toInt() else null
            children.forEachIndexed { index, child ->
                val first = child[FirstBaseline]
                val step = pieces[index].baselineStep?.toInt() ?: defaultStep
                val top = if (previousBaseline == null || first == Int.MIN_VALUE || step == null) bottom
                else previousBaseline + step - first
                tops[index] = top
                bottom = top + child.height
                previousBaseline = child[LastBaseline].takeUnless { it == Int.MIN_VALUE }?.let { top + it }
            }
            val layoutWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else children.maxOfOrNull { it.width } ?: 0
            layout(layoutWidth.coerceIn(constraints.minWidth, constraints.maxWidth), bottom.coerceIn(constraints.minHeight, constraints.maxHeight)) {
                children.forEachIndexed { index, child ->
                    if (index < children.lastIndex || cacheable) child.placeRelativeWithLayer(0, tops[index])
                    else child.placeRelative(0, tops[index])
                }
            }
        }
    }
}

@Composable
private fun ShortTextContent(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier,
    align: TextAlign?,
    overflow: TextOverflow,
    inlineContent: Map<String, InlineTextContent>,
    fonts: CustomTextFonts,
    cacheable: Boolean,
) {
    val styled = remember(text, fonts, cacheable) { fonts.applyTo(text, cacheable) }
    val observer = LocalTextWorkObserver.current
    val selecting = isInlineSelectionActive()
    val viewport = LocalContentViewport.current
    val canCanvasFastPath = cacheable &&
        !selecting &&
        viewport != null &&
        observer == null &&
        inlineContent.isEmpty() &&
        overflow == TextOverflow.Visible &&
        styled.isNotEmpty() &&
        styled.getLinkAnnotations(0, styled.length).isEmpty()
    if (canCanvasFastPath) {
        val resolvedColor = style.color.takeOrElse { LocalContentColor.current }
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val fontResolver = LocalFontFamilyResolver.current
        val holder = remember { CachedParagraphHolder() }
        Layout(
            modifier = modifier
                .semantics { this.text = styled }
                .drawBehind {
                    holder.layout?.let { drawText(textLayoutResult = it, color = resolvedColor) }
                },
        ) { _, constraints ->
            val measured = ParagraphLayoutCache.getOrMeasure(
                text = styled,
                style = style,
                textAlign = align,
                constraints = constraints,
                density = density,
                layoutDirection = layoutDirection,
                fontFamilyResolver = fontResolver,
            )
            holder.layout = measured
            val w = measured.size.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val h = measured.size.height.coerceIn(constraints.minHeight, constraints.maxHeight)
            val firstBase = measured.firstBaseline.roundToInt()
            val lastBase = measured.lastBaseline.roundToInt()
            layout(
                width = w,
                height = h,
                alignmentLines = mapOf(FirstBaseline to firstBase, LastBaseline to lastBase),
            ) {}
        }
        return
    }
    val selection = inlineSelectionText(styled)
    val trace = if (observer == null) Modifier else Modifier.drawWithContent {
        observer.recorded(0)
        drawContent()
    }
    Text(
        text = selection?.text ?: styled,
        style = style,
        textAlign = align,
        overflow = overflow,
        inlineContent = inlineContent,
        modifier = modifier.then(selection?.modifier ?: Modifier).then(trace),
        onTextLayout = { layout ->
            selection?.onTextLayout?.invoke(layout)
            observer?.measured(0)
        },
    )
}

private class CachedParagraphHolder {
    var layout: TextLayoutResult? = null
}

internal interface TextWorkObserver {
    fun measured(start: Int)
    fun recorded(start: Int)
}
internal val LocalTextWorkObserver = androidx.compose.runtime.compositionLocalOf<TextWorkObserver?> { null }

@Composable
private fun StableTextPieceContent(
    piece: StableTextPiece,
    style: TextStyle,
    align: TextAlign?,
    overflow: TextOverflow,
    inlineContent: Map<String, InlineTextContent>,
    fonts: CustomTextFonts,
    cacheable: Boolean,
) {
    val styled = remember(piece.text, fonts, cacheable) { fonts.applyTo(piece.text, cacheable) }
    val selection = inlineSelectionText(styled)
    val observer = LocalTextWorkObserver.current
    val trace = if (observer == null) Modifier else Modifier.drawWithContent {
        observer.recorded(piece.start)
        drawContent()
    }
    Text(
        text = selection?.text ?: styled,
        style = style.withTextDirection(piece.direction),
        textAlign = align,
        overflow = overflow,
        inlineContent = inlineContent,
        modifier = Modifier.fillMaxWidth().then(selection?.modifier ?: Modifier).then(trace),
        onTextLayout = { layout ->
            selection?.onTextLayout?.invoke(layout)
            observer?.measured(piece.start)
        },
    )
}

private class BooleanRef(var value: Boolean)
