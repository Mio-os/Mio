package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.designsystem.theme.CustomTextFonts

internal data class StableTextPiece(
    val start: Int,
    val text: AnnotatedString,
    val direction: TextDirection,
    val baselineStep: Float?,
)

/** Bounded lookahead chooses actual line starts, including styled text, bidi and inline placeholders. */
internal class StableTextLayout private constructor(
    private val source: AnnotatedString,
    val sealed: List<StableTextPiece>,
    val tail: StableTextPiece,
    private val separator: String?,
) {
    fun extend(
        text: AnnotatedString,
        measurer: TextMeasurer,
        style: TextStyle,
        width: Int,
        inlineContent: Map<String, InlineTextContent>,
        fonts: CustomTextFonts = CustomTextFonts.System,
    ): StableTextLayout {
        if (text == source) return this
        val reusable = if (samePrefix(text, tail.start)) this else empty
        var start = reusable.tail.start
        var direction = reusable.tail.direction
        var step = reusable.tail.baselineStep
        var seam = reusable.separator
        var extended: MutableList<StableTextPiece>? = null
        val paragraphOnly = style.textAlign == androidx.compose.ui.text.style.TextAlign.Justify ||
            style.lineBreak == androidx.compose.ui.text.style.LineBreak.Paragraph ||
            style.lineBreak == androidx.compose.ui.text.style.LineBreak.Heading ||
            text.text.any { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
        while (text.length - start > Lookahead && width > 0 && width != Constraints.Infinity) {
            val rawEnd = (start + Lookahead).let { if (text.text[it - 1].isHighSurrogate()) it - 1 else it }
            val trial = fonts.applyTo(text.subSequence(start, rawEnd), cacheable = false)
            val placeholders = trial.getStringAnnotations(0, trial.length).mapNotNull { range ->
                inlineContent[range.item]?.let { AnnotatedString.Range(it.placeholder, range.start, range.end) }
            }
            val result = measurer.measure(trial, style.withTextDirection(direction),
                constraints = Constraints(maxWidth = width), placeholders = placeholders)
            val candidates = (1 until result.lineCount - 2).filter {
                val before = text.text[start + result.getLineStart(it) - 1]
                before != '\u00ad' && (!paragraphOnly || before == '\n')
            }
            val line = candidates.firstOrNull { result.getLineStart(it) >= BlockChars } ?: candidates.lastOrNull() ?: break
            val next = start + result.getLineStart(line)
            var end = next
            val nextSeam = if (text.text[end - 1] == '\n') {
                end--
                if (end > start && text.text[end - 1] == '\r') { end--; "\r\n" } else "\n"
            } else ""
            if (end <= start) break
            val output = extended ?: reusable.sealed.toMutableList().also { extended = it }
            output += piece(text, start, end, seam, direction, step)
            step = result.getLineBaseline(line) - result.getLineBaseline(line - 1)
            direction = if (nextSeam.isNotEmpty()) TextDirection.Unspecified else when (result.getParagraphDirection(next - start)) {
                ResolvedTextDirection.Ltr -> TextDirection.Ltr
                ResolvedTextDirection.Rtl -> TextDirection.Rtl
            }
            seam = nextSeam
            start = next
        }
        return StableTextLayout(text, extended ?: reusable.sealed,
            piece(text, start, text.length, seam, direction, step), seam)
    }

    private fun samePrefix(text: AnnotatedString, end: Int): Boolean {
        if (end == 0) return true
        if (text.length < end || !text.text.regionMatches(0, source.text, 0, end)) return false
        // A late closing delimiter may restyle an earlier prefix; text equality alone is insufficient.
        return text.spanStyles.prefix(end) == source.spanStyles.prefix(end) &&
            text.paragraphStyles.prefix(end) == source.paragraphStyles.prefix(end) &&
            text.getStringAnnotations(0, end).prefix(end) == source.getStringAnnotations(0, end).prefix(end) &&
            text.getLinkAnnotations(0, end).prefix(end) == source.getLinkAnnotations(0, end).prefix(end)
    }

    companion object {
        private const val BlockChars = 1024
        private const val Lookahead = 2048
        val empty = StableTextLayout(AnnotatedString(""), emptyList(),
            StableTextPiece(0, AnnotatedString(""), TextDirection.Unspecified, null), null)
    }
}

private fun <T> List<AnnotatedString.Range<T>>.prefix(end: Int): List<AnnotatedString.Range<T>> =
    mapNotNull { if (it.start < end) AnnotatedString.Range(it.item, it.start, minOf(it.end, end), it.tag) else null }

private fun piece(
    text: AnnotatedString, start: Int, end: Int, separator: String?, direction: TextDirection, step: Float?,
): StableTextPiece {
    val slice = text.subSequence(start, end)
    val annotated = if (separator == null || separator == "\n" || slice.isEmpty()) slice else {
        AnnotatedString.Builder(slice).apply { addStringAnnotation(ContentSourceSeparator, separator, 0, length) }.toAnnotatedString()
    }
    return StableTextPiece(start, annotated, direction, step)
}

internal fun TextStyle.withTextDirection(direction: TextDirection): TextStyle =
    if (direction == TextDirection.Unspecified) this else copy(textDirection = direction,
        textIndent = textIndent?.let { androidx.compose.ui.text.style.TextIndent(it.restLine, it.restLine) })
