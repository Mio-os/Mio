package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import kotlin.math.ceil

private class TextLayoutSlot { var value = StableTextLayout.empty }

/** Every stable piece keeps both its Text node and display list while its neighbour grows. */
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
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val placeholderSizes = remember(inlineContent) { inlineContent.mapValues { it.value.placeholder } }
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val slot = remember(style, width, measurer, fonts, textAlign, placeholderSizes) { TextLayoutSlot() }
        val model = remember(text, slot, inlineContent) {
            slot.value.extend(text, measurer, style.copy(textAlign = textAlign ?: style.textAlign), width, inlineContent, fonts)
        }
        SideEffect { slot.value = model }
        val pieces = remember(model) { model.sealed + model.tail }
        Layout(content = {
            pieces.forEach { block -> key(block.start) {
                val pieceCacheable = block !== model.tail || cacheable
                val ids = remember(block.text) { block.text.getStringAnnotations(0, block.text.length).map { it.item }.toSet() }
                val localInline = remember(ids, inlineContent) { if (ids.isEmpty()) emptyMap() else inlineContent.filterKeys { it in ids } }
                StableTextPieceContent(block, style, textAlign, overflow, localInline, fonts, pieceCacheable)
            } }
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

internal interface TextWorkObserver {
    fun measured(start: Int)
    fun recorded(start: Int)
}
internal val LocalTextWorkObserver = androidx.compose.runtime.compositionLocalOf<TextWorkObserver?> { null }

@Composable
private fun StableTextPieceContent(piece: StableTextPiece, style: TextStyle, align: TextAlign?, overflow: TextOverflow,
    inlineContent: Map<String, InlineTextContent>, fonts: CustomTextFonts, cacheable: Boolean) {
    val styled = remember(piece.text, fonts, cacheable) { fonts.applyTo(piece.text, cacheable) }
    val selection = inlineSelectionText(styled)
    val observer = LocalTextWorkObserver.current
    val trace = if (observer == null) Modifier else Modifier.drawWithContent {
        observer.recorded(piece.start); drawContent()
    }
    Text(selection?.text ?: styled, style = style.withTextDirection(piece.direction), textAlign = align,
        overflow = overflow, inlineContent = inlineContent,
        modifier = Modifier.fillMaxWidth().then(selection?.modifier ?: Modifier).then(trace),
        onTextLayout = { layout -> selection?.onTextLayout?.invoke(layout); observer?.measured(piece.start) })
}
