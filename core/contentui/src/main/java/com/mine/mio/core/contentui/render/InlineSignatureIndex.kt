package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.contentui.document.InlineNode
import java.util.IdentityHashMap

internal class InlineSignatureIndex {
    private data class Entry(val signature: String, val settled: Boolean, val draft: ParagraphDraftSlot)
    private val signatures = IdentityHashMap<List<InlineNode>, Entry>()
    fun add(nodes: List<InlineNode>, draft: ParagraphDraftSlot) { signatures[nodes] = Entry(inlineContentSignature(nodes), false, draft) }
    fun addAll(other: InlineSignatureIndex, settled: Boolean) {
        other.signatures.forEach { (nodes, entry) -> signatures[nodes] = if (settled && !entry.settled) entry.copy(settled = true) else entry }
    }
    fun get(nodes: List<InlineNode>): String? = signatures[nodes]?.signature
    fun settled(nodes: List<InlineNode>): Boolean = signatures[nodes]?.settled == true
    fun draft(nodes: List<InlineNode>): ParagraphDraftSlot? = signatures[nodes]?.draft
}
internal val LocalInlineSignatureIndex = compositionLocalOf<InlineSignatureIndex?> { null }
