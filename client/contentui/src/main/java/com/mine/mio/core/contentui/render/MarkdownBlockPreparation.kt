package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import java.util.IdentityHashMap

/** Node identity already incorporates the compiler's dependency reconciliation. */
internal class MarkdownBlockPreparation(previous: MarkdownBlockPreparation? = null) {
    private var previousNodes = previous?.nodes
    private var previousKeys = previous?.keys
    private var previousCodes = previous?.codesBySlot
    private var previousDrafts = previous?.draftsBySlot
    private var previousTables = previous?.tablesBySlot
    private val nodes = IdentityHashMap<DocumentBlock, PreparedNode>()
    private val keys = HashMap<NodeKey, PreparedNode>()
    private val codesBySlot = HashMap<String, MarkdownCodeSource>()
    private val draftsBySlot = HashMap<String, ParagraphDraftSlot>()
    private val tablesBySlot = HashMap<String, TableModel>()
    private data class NodeKey(val slot: String, val revision: Long, val ordinal: Int?)
    private fun key(block: DocumentBlock) = NodeKey(block.blockId, block.blockDependencyRevision,
        (block as? DocumentBlock.CodeFence)?.codeOrdinal)

    private class PreparedNode(
        val block: StableMarkdownBlock,
        val codes: List<MarkdownCodeSource>,
        val children: List<PreparedNode>,
        val draft: ParagraphDraftSlot?,
    )

    fun prepare(block: DocumentBlock): StableMarkdownBlock = node(block).block

    fun codesForBlock(block: DocumentBlock): List<MarkdownCodeSource> = node(block).codes

    // 构造完成后立刻断开上一帧 5 张临时 Map 引用，杜绝缓存 MarkdownArtifact 隐性滞留双倍对象图。
    fun releasePrevious() {
        previousNodes = null
        previousKeys = null
        previousCodes = null
        previousDrafts = null
        previousTables = null
    }

    private fun node(block: DocumentBlock): PreparedNode {
        nodes[block]?.let { return it }
        previousNodes?.get(block)?.let { return it.also(::adopt) }
        previousKeys?.get(key(block))?.let { node ->
            adopt(node)
            nodes[block] = node
            return node
        }
        val children = when (block) {
            is DocumentBlock.ListBlock -> block.items.flatMap { it.blocks }
            is DocumentBlock.Blockquote -> block.children
            is DocumentBlock.Details -> block.children
            is DocumentBlock.StyledContainer -> block.children
            else -> emptyList()
        }.map(::node)
        val codes = when (block) {
            is DocumentBlock.CodeFence -> listOf(markdownCodeSource(block, previousCodes?.get(block.blockId)))
            else -> children.flatMap { it.codes }
        }
        val ownDraft = when (block) {
            is DocumentBlock.Paragraph, is DocumentBlock.Heading, is DocumentBlock.Details ->
                (previousDrafts?.get(block.blockId) ?: ParagraphDraftSlot()).also { draftsBySlot[block.blockId] = it }
            else -> null
        }
        val signatures = InlineSignatureIndex().apply {
            children.forEach { child -> child.block.inlineSignatures?.let {
                addAll(it, previousKeys?.containsKey(key(child.block.block)) == true)
            } }
            when (block) {
                is DocumentBlock.Paragraph -> add(block.inlines, ownDraft!!)
                is DocumentBlock.Heading -> add(block.inlines, ownDraft!!)
                is DocumentBlock.Details -> add(block.summary, ownDraft!!)
                else -> Unit
            }
        }
        val childSignatures = if (children.isEmpty()) null else children.map { it.block.signature }
        return PreparedNode(
            StableMarkdownBlock(
                signature = blockContentSignature(block, childSignatures), block = block,
                codeSource = if (block is DocumentBlock.CodeFence) codes.single() else null,
                tableModel = (block as? DocumentBlock.Table)?.let { buildTableModel(it, previousTables?.get(it.blockId)) },
            ).also { it.inlineSignatures = signatures }, codes, children, ownDraft,
        ).also {
            nodes[block] = it; keys[key(block)] = it
            if (block is DocumentBlock.CodeFence) codesBySlot[block.blockId] = codes.single()
            it.block.tableModel?.let { table -> tablesBySlot[block.blockId] = table }
        }
    }

    private fun adopt(node: PreparedNode) {
        nodes[node.block.block] = node
        keys[key(node.block.block)] = node
        node.block.codeSource?.let { codesBySlot[node.block.block.blockId] = it }
        node.draft?.let { draftsBySlot[node.block.block.blockId] = it }
        node.block.tableModel?.let { tablesBySlot[node.block.block.blockId] = it }
        node.children.forEach(::adopt)
    }
}
