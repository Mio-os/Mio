package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.model.cache.WeightedLruCache

internal data class StableTextPiece(
    val start: Int,
    val text: AnnotatedString,
    val direction: TextDirection,
    val baselineStep: Float?,
)

private data class StableLayoutCacheKey(
    val text: AnnotatedString,
    val style: TextStyle,
    val width: Int,
    val fonts: CustomTextFonts,
    val placeholderCount: Int,
)

/** Bounded lookahead chooses actual line starts, including styled text, bidi and inline placeholders. */
internal class StableTextLayout private constructor(
    private val source: AnnotatedString,
    val sealed: List<StableTextPiece>,
    val tail: StableTextPiece,
    private val separator: String?,
    private val hasBidiControl: Boolean,
) {
    fun extend(
        text: AnnotatedString,
        measurer: TextMeasurer,
        style: TextStyle,
        width: Int,
        inlineContent: Map<String, InlineTextContent>,
        fonts: CustomTextFonts = CustomTextFonts.System,
        cacheable: Boolean = false,
    ): StableTextLayout {
        if (text == source) return this
        val cacheKey = if (cacheable && inlineContent.isEmpty() && text.length > Lookahead && width > 0 && width != Constraints.Infinity) {
            StableLayoutCacheKey(text, style, width, fonts, 0)
        } else null
        cacheKey?.let { settledCache.get(it)?.let { cached -> return cached } }

        val reusable = if (samePrefix(text, tail.start)) this else empty
        var start = reusable.tail.start
        var direction = reusable.tail.direction
        var step = reusable.tail.baselineStep
        var seam = reusable.separator
        var extended: MutableList<StableTextPiece>? = null
        // 仅扫描相对上次 source 的新增区间，避免每次追加都 O(N) 扫描整段双向控制符。
        val bidiScanFrom = if (reusable === this && text.length >= source.length) source.length else 0
        val hasBidi = (reusable === this && hasBidiControl) || containsBidiControl(text.text, bidiScanFrom)
        val paragraphOnly = style.textAlign == androidx.compose.ui.text.style.TextAlign.Justify ||
            style.lineBreak == androidx.compose.ui.text.style.LineBreak.Paragraph ||
            style.lineBreak == androidx.compose.ui.text.style.LineBreak.Heading ||
            hasBidi
        while (text.length - start > Lookahead && width > 0 && width != Constraints.Infinity) {
            val rawEnd = (start + Lookahead).let { if (text.text[it - 1].isHighSurrogate()) it - 1 else it }
            val trial = fonts.applyTo(text.subSequence(start, rawEnd), cacheable = false)
            val placeholders = trial.getStringAnnotations(0, trial.length).mapNotNull { range ->
                inlineContent[range.item]?.let { AnnotatedString.Range(it.placeholder, range.start, range.end) }
            }
            val result = measurer.measure(
                trial,
                style.withTextDirection(direction),
                constraints = Constraints(maxWidth = width),
                placeholders = placeholders,
            )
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
        return StableTextLayout(
            source = text,
            sealed = extended ?: reusable.sealed,
            tail = piece(text, start, text.length, seam, direction, step),
            separator = seam,
            hasBidiControl = hasBidi,
        ).also { built ->
            if (cacheKey != null) settledCache.put(cacheKey, built)
        }
    }

    private fun samePrefix(text: AnnotatedString, end: Int): Boolean {
        if (end == 0) return true
        if (text.length < end || !text.text.regionMatches(0, source.text, 0, end)) return false
        // 零列表分配比对 [0, end) 区间内的样式与注解，避免每次追加拷贝 4 份子表。
        return samePrefixRanges(text.spanStyles, source.spanStyles, end) &&
            samePrefixRanges(text.paragraphStyles, source.paragraphStyles, end) &&
            samePrefixRanges(text.getStringAnnotations(0, end), source.getStringAnnotations(0, end), end) &&
            samePrefixRanges(text.getLinkAnnotations(0, end), source.getLinkAnnotations(0, end), end)
    }

    companion object {
        private const val BlockChars = 1024
        internal const val Lookahead = 2048
        val empty = StableTextLayout(
            source = AnnotatedString(""),
            sealed = emptyList(),
            tail = StableTextPiece(0, AnnotatedString(""), TextDirection.Unspecified, null),
            separator = null,
            hasBidiControl = false,
        )
        private val settledCache = WeightedLruCache<StableLayoutCacheKey, StableTextLayout>(64, 4L * 1024 * 1024) { key, layout ->
            key.text.length * 2L + (layout.sealed.size + 1) * 160L
        }

        internal fun trimToFraction(fraction: Float) = settledCache.trimToFraction(fraction)
        internal fun clearCache() = settledCache.clear()
    }
}

private fun containsBidiControl(text: String, from: Int): Boolean {
    for (i in from until text.length) {
        val c = text[i]
        if (c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069') return true
    }
    return false
}

private fun <T> samePrefixRanges(
    a: List<AnnotatedString.Range<T>>,
    b: List<AnnotatedString.Range<T>>,
    end: Int,
): Boolean {
    var i = 0
    var j = 0
    while (true) {
        while (i < a.size && a[i].start >= end) i++
        while (j < b.size && b[j].start >= end) j++
        if (i >= a.size || j >= b.size) return i >= a.size && j >= b.size
        val ra = a[i++]
        val rb = b[j++]
        if (ra.start != rb.start ||
            minOf(ra.end, end) != minOf(rb.end, end) ||
            ra.tag != rb.tag ||
            ra.item != rb.item
        ) return false
    }
}

private fun piece(
    text: AnnotatedString,
    start: Int,
    end: Int,
    separator: String?,
    direction: TextDirection,
    step: Float?,
): StableTextPiece {
    val slice = text.subSequence(start, end)
    val annotated = if (separator == null || separator == "\n" || slice.isEmpty()) slice else {
        AnnotatedString.Builder(slice).apply { addStringAnnotation(ContentSourceSeparator, separator, 0, length) }.toAnnotatedString()
    }
    return StableTextPiece(start, annotated, direction, step)
}

internal fun TextStyle.withTextDirection(direction: TextDirection): TextStyle =
    if (direction == TextDirection.Unspecified) this else copy(
        textDirection = direction,
        textIndent = textIndent?.let { androidx.compose.ui.text.style.TextIndent(it.restLine, it.restLine) },
    )
