package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.MathBlock
import com.mine.mio.core.contentui.render.loadMarkdownArtifact
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.inlinesSelectionText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Clipboard representation of the display document, independent of the current page window. */
internal suspend fun wholeMarkdownSelectionText(body: MessageSelectionBody): String = withContext(Dispatchers.Default) {
    if (!body.markdownEnabled) return@withContext body.parts.joinToString("\n")
    val parts = mutableListOf<String>()
    for (source in body.parts) {
        val artifact = loadMarkdownArtifact(source, latex = body.latexEnabled)
        parts.appendMarkdownSelectionBlocks(artifact.blocks)
    }
    parts.joinToString("\n")
}

internal fun blocksSelectionText(blocks: List<DocumentBlock>): String {
    val lines = ArrayList<String>(blocks.size * 2)
    lines.appendMarkdownSelectionBlocks(blocks)
    return lines.joinToString("\n")
}

private fun MutableList<String>.appendMarkdownSelectionBlocks(blocks: List<DocumentBlock>) {
    for (block in blocks) {
        when (block) {
            is DocumentBlock.Paragraph -> {
                inlinesSelectionText(block.inlines).takeIf { it.isNotBlank() }?.let(::add)
            }
            is DocumentBlock.Heading -> {
                inlinesSelectionText(block.inlines).takeIf { it.isNotBlank() }?.let(::add)
            }
            is DocumentBlock.CodeFence -> add(block.code)
            is DocumentBlock.MathBlock -> add("\$\$${block.latex}\$\$")
            is DocumentBlock.Table -> {
                for (row in block.rows) {
                    for (cell in row.cells) {
                        inlinesSelectionText(cell.inlines).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            is DocumentBlock.ListBlock -> {
                block.items.forEachIndexed { index, item ->
                    add(if (block.ordered) "${item.ordinal ?: (block.startNumber + index)}. " else "• ")
                    appendMarkdownSelectionBlocks(item.blocks)
                }
            }
            is DocumentBlock.Blockquote -> appendMarkdownSelectionBlocks(block.children)
            is DocumentBlock.Details -> {
                inlinesSelectionText(block.summary).takeIf { it.isNotBlank() }?.let(::add)
                appendMarkdownSelectionBlocks(block.children)
            }
            is DocumentBlock.StyledContainer -> appendMarkdownSelectionBlocks(block.children)
            is DocumentBlock.ImageBlock, is DocumentBlock.SvgBlock, is DocumentBlock.ThematicBreak -> Unit
        }
    }
}
