package com.mine.mio.feature.chat.message

import androidx.compose.ui.text.AnnotatedString
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.inlineFormulaSelectionText

private data class InlinePiece(val display: SourceSpan, val canonical: SourceSpan, val s2: SourceSpan?)
private data class InlineBoundary(val display: SourceSpan, val canonicalOffset: Int)

// Display and copy have distinct cursors: BR is a real S3 newline; inline image
// alt is displayed but deliberately absent from the existing canonical document.
// A real leaf anchors this semantic sequence to S3, including sliced paragraphs.
internal class DocumentInlineSelectionProjection(
    val fragments: List<CanonicalTextFragment>,
    val boundaries: List<CanonicalTextBoundary>,
    val span: SourceSpan?,
) {
    fun annotate(text: AnnotatedString, owner: MessageInteraction.Selecting?): AnnotatedString =
        canonicalSelectionAnnotations(text, owner, fragments, boundaries)
}

internal fun CanonicalSelectionDocument.inlineSelectionProjection(inlines: List<InlineNode>): DocumentInlineSelectionProjection {
    val pieces = mutableListOf<InlinePiece>()
    val boundaries = mutableListOf<InlineBoundary>()
    var display = 0
    var canonical = 0
    fun copy(value: String, source: SourceSpan? = null) {
        pieces += InlinePiece(SourceSpan(display, display + value.length), SourceSpan(canonical, canonical + value.length), source)
        display += value.length; canonical += value.length
    }
    fun visit(nodes: List<InlineNode>) {
        for (node in nodes) when (node) {
            is InlineNode.Text -> copy(node.value, node.s2Span)
            is InlineNode.CodeSpan -> copy(node.code, node.s2Span)
            is InlineNode.InlineMath -> copy(inlineFormulaSelectionText(node.latex), node.s2Span)
            is InlineNode.LineBreak -> copy("\n")
            is InlineNode.InlineImage -> if (node.alt.isNotBlank()) {
                boundaries += InlineBoundary(SourceSpan(display, display + node.alt.length), canonical)
                display += node.alt.length
            }
            is InlineNode.Strong -> visit(node.children)
            is InlineNode.Emphasis -> visit(node.children)
            is InlineNode.Strikethrough -> visit(node.children)
            is InlineNode.Link -> visit(node.children)
            is InlineNode.StyledSpan -> visit(node.children)
        }
    }
    visit(inlines)
    val origin = pieces.firstNotNullOfOrNull { piece ->
        piece.s2?.takeUnless { it.isEmpty }?.let { s2Span(it) }?.takeIf { it.length == piece.canonical.length }
            ?.let { it.start - piece.canonical.start }?.takeIf { it >= baseOffset }
    }
    val fragments = if (origin == null) emptyList() else pieces.map {
        CanonicalTextFragment(it.display, SourceSpan(origin + it.canonical.start, origin + it.canonical.end))
    }
    return DocumentInlineSelectionProjection(fragments,
        boundaries.map { CanonicalTextBoundary(it.display, origin?.plus(it.canonicalOffset)) },
        origin?.let { SourceSpan(it, it + canonical) })
}
