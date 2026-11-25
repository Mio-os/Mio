package com.mine.mio.feature.chat.message

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PiecewiseIntervalMap
import com.mine.mio.feature.chat.message.document.SourceSpan

// Only mounted selectable fragments carry offsets. The document remains immutable and
// can contain uncomposed middle rows; native handles and registration remain native.
internal val LocalCanonicalSelectionSpan = compositionLocalOf<SourceSpan?> { null }
internal val LocalCanonicalSelectionOwner = compositionLocalOf<MessageInteraction.Selecting?> { null }
private const val CanonicalCharacterTag = "mio.selection.canonicalCharacter"
private const val CanonicalBoundaryTag = "mio.selection.canonicalBoundary"
private const val CanonicalExcludedTag = "mio.selection.excluded"

internal data class CanonicalTextFragment(val displaySpan: SourceSpan, val sourceSpan: SourceSpan)
internal data class CanonicalTextBoundary(val displaySpan: SourceSpan, val sourceOffset: Int?)

internal fun canonicalSelectionAnnotations(
    text: AnnotatedString,
    owner: MessageInteraction.Selecting?,
    span: SourceSpan?,
): AnnotatedString {
    if (span == null) return text
    return canonicalSelectionAnnotations(text, owner, listOf(CanonicalTextFragment(SourceSpan(0, text.length), span)), emptyList())
}

internal fun canonicalSelectionAnnotations(
    text: AnnotatedString,
    owner: MessageInteraction.Selecting?,
    fragments: List<CanonicalTextFragment>,
    boundaries: List<CanonicalTextBoundary>,
): AnnotatedString {
    val document = owner?.body?.canonicalText ?: return text
    var added = false
    val annotated = AnnotatedString.Builder(text).apply {
        // Per-character identities survive AnnotatedString.subSequence clipping. A
        // whole-run annotation cannot tell an internal endpoint in repeated text.
        for ((display, source) in fragments) {
            if (display.start < 0 || display.end > text.length || source.start < 0 || source.end > document.length ||
                display.length != source.length || !document.regionMatches(source.start, text.text, display.start, display.length)) continue
            for (index in 0 until display.length) {
                addStringAnnotation(CanonicalCharacterTag, "${owner.selectionId}:${source.start + index}", display.start + index, display.start + index + 1)
                added = true
            }
        }
        for ((display, offset) in boundaries) {
            if (display.isEmpty || display.start < 0 || display.end > text.length) continue
            addStringAnnotation(CanonicalExcludedTag, owner.selectionId.toString(), display.start, display.end)
            if (offset != null && offset in 0..document.length) {
                addStringAnnotation(CanonicalBoundaryTag, "${owner.selectionId}:$offset", display.start, display.end)
            }
            added = true
        }
    }.toAnnotatedString()
    return if (added) annotated else text
}

internal fun canonicalSelectedText(owner: MessageInteraction.Selecting, selected: List<AnnotatedString>): String? {
    val document = owner.body.canonicalText ?: return null
    if (selected.isNotEmpty() && selected.all { fragment ->
        fragment.indices.all { index -> fragment.getStringAnnotations(CanonicalExcludedTag, index, index + 1).any { it.item == owner.selectionId.toString() } }
    }) return ""
    val span = canonicalSelectedSpan(owner, selected) ?: return null
    return document.substring(span.start, span.end)
}

internal fun canonicalSelectedSpan(owner: MessageInteraction.Selecting, selected: List<AnnotatedString>): SourceSpan? {
    val document = owner.body.canonicalText ?: return null
    val firstFragment = selected.firstOrNull { it.isNotEmpty() } ?: return null
    val lastFragment = selected.last { it.isNotEmpty() }
    val a = canonicalEndpoint(owner, firstFragment, 0, end = false) ?: return null
    val b = canonicalEndpoint(owner, lastFragment, lastFragment.lastIndex, end = true) ?: return null
    // Intermediate content belongs to the immutable document, including uncomposed
    // rows. Only the two clipped, owner-bound endpoint identities are required.
    val first = minOf(a, b)
    val last = maxOf(a, b)
    val start = PiecewiseIntervalMap.clampToCodePointBoundary(document, first, EndpointAffinity.LEADING)
    val end = PiecewiseIntervalMap.clampToCodePointBoundary(document, last, EndpointAffinity.TRAILING)
    return SourceSpan(start, end)
}

private fun canonicalEndpoint(owner: MessageInteraction.Selecting, text: AnnotatedString, index: Int, end: Boolean): Int? {
    canonicalCharacterOffset(owner, text, index)?.let { return it + if (end) 1 else 0 }
    val prefix = "${owner.selectionId}:"
    val boundary = text.getStringAnnotations(CanonicalBoundaryTag, index, index + 1).singleOrNull() ?: return null
    if (!boundary.item.startsWith(prefix)) return null
    return boundary.item.removePrefix(prefix).toIntOrNull()?.takeIf { it in 0..(owner.body.canonicalText?.length ?: -1) }
}

// Reproject the immutable source endpoints into only the currently registered Texts.
// Native selection keeps the handles and draws subselections for newly mounted rows.
internal fun canonicalNativeRange(
    owner: MessageInteraction.Selecting,
    span: SourceSpan,
    texts: List<AnnotatedString>,
): TextRange? {
    if (span.isEmpty) return null
    var base = 0
    var start: Int? = null
    var end: Int? = null
    for (text in texts) {
        for (annotation in text.getStringAnnotations(CanonicalCharacterTag, 0, text.length)) {
            val index = annotation.start
            if (index !in text.indices) continue
            val source = canonicalAnnotationOffset(owner, text, annotation) ?: continue
            if (source == span.start) {
                if (start != null) return null
                start = base + index
            }
            if (source == span.end - 1) {
                if (end != null) return null
                end = base + index + 1
            }
        }
        base += text.length
    }
    return TextRange(start ?: return null, end ?: return null)
}

private fun canonicalCharacterOffset(owner: MessageInteraction.Selecting, fragment: AnnotatedString, index: Int): Int? {
    val annotation = fragment.getStringAnnotations(CanonicalCharacterTag, index, index + 1).singleOrNull() ?: return null
    if (annotation.start != index) return null
    return canonicalAnnotationOffset(owner, fragment, annotation)
}

private fun canonicalAnnotationOffset(
    owner: MessageInteraction.Selecting,
    fragment: AnnotatedString,
    annotation: AnnotatedString.Range<String>,
): Int? {
    val document = owner.body.canonicalText ?: return null
    val index = annotation.start
    val prefix = "${owner.selectionId}:"
    if (index !in fragment.indices || annotation.end != index + 1 || !annotation.item.startsWith(prefix)) return null
    val offset = annotation.item.removePrefix(prefix).toIntOrNull() ?: return null
    return offset.takeIf { it in document.indices && document[it] == fragment[index] }
}
