package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.message.ReasoningSeparator
import kotlin.math.ceil

private const val ReasoningBlockChars = 1024
private const val ReasoningLookaheadChars = 2048
private const val ReasoningMinParagraphGroup = 256

@Composable
internal fun ReasoningText(content: String) {
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.textColors.secondary
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val text = remember(content) { content.trimEnd() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val slot = remember(measurer, style, width) { ReasoningLayoutSlot() }
        val model = remember(text, slot) { slot.layout.extend(text, measurer, style, width) }
        SideEffect { slot.layout = model }
        ReasoningTextColumn(style) {
            model.sealed.forEach { block ->
                key(block.start) {
                    Text(block.text, Modifier.fillMaxWidth(), color, style = style.withDirection(block.direction))
                }
            }
            key(model.tail.start) {
                val tail = model.tail
                Text(tail.text, Modifier.fillMaxWidth(), color, style = style.withDirection(tail.direction))
            }
        }
    }
}

@Composable
private fun ReasoningTextColumn(style: TextStyle, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val lineHeight = ceil(style.lineHeight.toPx()).toInt()
        val children = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val tops = IntArray(children.size)
        var height = 0
        var previousBaseline: Int? = null
        for ((index, child) in children.withIndex()) {
            val top = reasoningBlockTop(previousBaseline, child[FirstBaseline], lineHeight, height)
            tops[index] = top
            height = top + child.height
            previousBaseline = child[LastBaseline].takeUnless { it == Int.MIN_VALUE }?.let { top + it }
        }
        layout(constraints.maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            children.forEachIndexed { index, child ->
                // Stable text keeps its display list when the tail or the containing reply redraws.
                if (index < children.lastIndex) {
                    child.placeRelativeWithLayer(0, tops[index])
                } else {
                    child.placeRelative(0, tops[index])
                }
            }
        }
    }
}

// Standalone text nodes include font clearance on both outside edges. Align seams
// by their baselines so those edges don't accumulate at each split.
internal fun reasoningBlockTop(previous: Int?, first: Int, lineHeight: Int, bottom: Int): Int =
    if (previous == null || first == Int.MIN_VALUE) bottom else previous + lineHeight - first

private class ReasoningLayoutSlot {
    var layout = ReasoningLayout.empty
}

internal data class ReasoningTextBlock(
    val start: Int,
    val text: AnnotatedString,
    val direction: TextDirection,
)

internal class ReasoningLayout private constructor(
    private val source: String,
    val sealed: List<ReasoningTextBlock>,
    private val tailSeparator: String?,
    val tail: ReasoningTextBlock,
) {
    fun extend(text: String, measurer: TextMeasurer, style: TextStyle, width: Int): ReasoningLayout {
        if (text == source) return this
        val reusable = if (tail.start == 0 || text.regionMatches(0, source, 0, tail.start)) this else empty
        var start = reusable.tail.start
        var direction = reusable.tail.direction
        var separator = reusable.tailSeparator
        var extendedBlocks: MutableList<ReasoningTextBlock>? = null
        while (start < text.length) {
            val cut = paragraphCut(text, start, separator == "") ?: softCut(text, start, measurer, style, direction, width)
                ?: break
            val blocks = extendedBlocks ?: reusable.sealed.toMutableList().also { extendedBlocks = it }
            blocks += block(text, start, cut.end, separator, cut.direction ?: direction)
            start = cut.end + cut.separator.length
            separator = cut.separator
            direction = if (separator.isEmpty()) cut.direction ?: direction else TextDirection.Unspecified
        }
        return ReasoningLayout(
            text, extendedBlocks ?: reusable.sealed, separator, block(text, start, text.length, separator, direction),
        )
    }

    companion object {
        val empty = ReasoningLayout("", emptyList(), null, ReasoningTextBlock(0, AnnotatedString(""), TextDirection.Unspecified))
    }
}

private data class ReasoningCut(val end: Int, val separator: String, val direction: TextDirection? = null)

private fun paragraphCut(text: String, start: Int, continuesLine: Boolean): ReasoningCut? {
    val remaining = text.length - start
    val newline = if (continuesLine || remaining > ReasoningLookaheadChars) {
        // A wrapped continuation inherits its paragraph's direction. Keep that
        // style from spilling into the next paragraph when a real break arrives.
        val first = text.indexOf('\n', start)
        if (continuesLine) first.takeIf { it in start until start + ReasoningLookaheadChars } ?: return null
        else {
            val last = text.lastIndexOf('\n', start + ReasoningBlockChars)
            last.takeIf { it >= start + ReasoningMinParagraphGroup }
                ?: first.takeIf { it in start until start + ReasoningLookaheadChars } ?: return null
        }
    } else {
        if (remaining <= ReasoningMinParagraphGroup) return null
        text.lastIndexOf('\n', minOf(text.lastIndex, start + ReasoningBlockChars))
            .takeIf { it - start >= ReasoningMinParagraphGroup } ?: return null
    }
    val crlf = newline > start && text[newline - 1] == '\r'
    val end = if (crlf) newline - 1 else newline
    // A soft line can turn into an empty continuation only when the model just appended
    // a newline at a previously chosen wrap. That newline belongs to the next selection seam.
    if (end <= start) return null
    return ReasoningCut(end, if (crlf) "\r\n" else "\n")
}

private fun softCut(
    text: String, start: Int, measurer: TextMeasurer, style: TextStyle, direction: TextDirection, width: Int,
): ReasoningCut? {
    if (text.length - start <= ReasoningLookaheadChars || width <= 0 || width == Constraints.Infinity) return null
    val end = start + ReasoningLookaheadChars
    val safeEnd = if (text[end - 1].isHighSurrogate()) end - 1 else end
    val result = measurer.measure(
        text = AnnotatedString(text.substring(start, safeEnd)),
        style = style.withDirection(direction),
        constraints = Constraints(maxWidth = width),
    )
    // Keep two laid-out lines after the cut, so the frozen line isn't the last
    // line of the trial layout and its word wrapping already got lookahead.
    val lines = (1 until result.lineCount - 2).filter { text[start + result.getLineStart(it) - 1] != '\u00ad' }
    val line = lines.firstOrNull { result.getLineStart(it) >= ReasoningBlockChars } ?: lines.lastOrNull() ?: return null
    val offset = result.getLineStart(line)
    val base = when (result.getParagraphDirection(offset)) {
        ResolvedTextDirection.Ltr -> TextDirection.Ltr
        ResolvedTextDirection.Rtl -> TextDirection.Rtl
    }
    return ReasoningCut(start + offset, "", base)
}

private fun TextStyle.withDirection(direction: TextDirection): TextStyle =
    if (direction == TextDirection.Unspecified) this else copy(textDirection = direction)

private fun block(source: String, start: Int, end: Int, separator: String?, direction: TextDirection): ReasoningTextBlock {
    val content = source.substring(start, end)
    val annotated = if (separator == null || separator == "\n" || content.isEmpty()) AnnotatedString(content)
    else buildAnnotatedString {
        append(content)
        addStringAnnotation(ReasoningSeparator, separator, 0, length)
    }
    return ReasoningTextBlock(start, annotated, direction)
}
