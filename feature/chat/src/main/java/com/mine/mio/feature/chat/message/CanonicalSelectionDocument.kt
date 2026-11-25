package com.mine.mio.feature.chat.message

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.SourceSpan

// The prepared document and its offset in the selected message's canonical text.
// Source spans supply identity; repeated display strings are never searched.
internal data class CanonicalSelectionDocument(val document: ChatDocument, val baseOffset: Int)
internal val LocalCanonicalSelectionDocument = compositionLocalOf<CanonicalSelectionDocument?> { null }

internal fun CanonicalSelectionDocument.inlineSpan(inlines: List<InlineNode>): SourceSpan? {
    return inlineSelectionProjection(inlines).span
}

internal fun CanonicalSelectionDocument.s2Span(span: SourceSpan): SourceSpan =
    document.sourceMap.s2ToS3.mapForward(span).span.let { SourceSpan(baseOffset + it.start, baseOffset + it.end) }

internal fun CanonicalSelectionDocument.blockSpan(block: DocumentBlock): SourceSpan =
    if (block is DocumentBlock.MathBlock) s2Span(block.s2Span) else
        document.sourceMap.s1ToS3(block.s1Span).span.let { SourceSpan(baseOffset + it.start, baseOffset + it.end) }
