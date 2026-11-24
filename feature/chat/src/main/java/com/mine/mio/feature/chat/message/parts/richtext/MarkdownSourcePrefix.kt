package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import com.mine.mio.feature.chat.message.LocalLiveTextSource
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.IdentityHashMap

/** One parse per model snapshot. Only the active source node is copied; completed blocks are reused. */
internal class MarkdownSourcePrefix(private val artifact: MarkdownArtifact) {
    private val lengths = IdentityHashMap<Node, Int>()
    val total = artifact.blocks.sumOf(::count)

    fun blocks(limit: Int): List<StableMarkdownBlock> {
        if (limit >= total) return artifact.stableBlocks
        var remaining = limit
        return buildList {
            for (block in artifact.stableBlocks) {
                if (remaining <= 0) break
                val length = count(block.node)
                if (length <= remaining) add(block)
                else {
                    val node = prefix(block.node, remaining)
                    val element = node as? Element
                    add(StableMarkdownBlock(
                        block.signature + ":prefix:" + remaining, node, block.formulas,
                        codeSource = element?.takeIf { it.tagName() == "pre" }?.let(::markdownCodeSource),
                        preOrdinal = block.preOrdinal,
                        tableModel = element?.takeIf { it.tagName() == "table" }?.let(::buildTableModel),
                    ))
                }
                remaining -= length
            }
        }
    }

    private fun count(node: Node): Int = lengths[node] ?: when (node) {
        is TextNode -> node.wholeText.length
        else -> if (node.childNodeSize() == 0) 1 else node.childNodes().sumOf(::count)
    }.also { lengths[node] = it }

    private fun prefix(node: Node, limit: Int): Node {
        if (node is TextNode) return TextNode(sourceTextPrefix(node.wholeText, limit))
        val copy = node.shallowClone()
        if (copy is Element) {
            var remaining = limit
            for (child in node.childNodes()) {
                if (remaining <= 0) break
                val length = count(child)
                copy.appendChild(if (length <= remaining) child.clone() else prefix(child, remaining))
                remaining -= length
            }
        }
        return copy
    }
}

// A Unicode pair and an extracted math placeholder are indivisible source units.
internal fun sourceTextPrefix(text: String, limit: Int): String {
    var end = limit.coerceAtMost(text.length)
    if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    val mathStart = text.lastIndexOf('\uE000', startIndex = (end - 1).coerceAtLeast(0))
    if (mathStart >= 0 && text.indexOf('\uE001', mathStart).let { it >= end }) end = mathStart
    return text.substring(0, end)
}

@Composable
internal fun presentedMarkdownBlocks(source: String, artifact: MarkdownArtifact): List<StableMarkdownBlock> {
    val window = LocalLiveTextSource.current ?: return artifact.stableBlocks
    val projection = remember(artifact) { MarkdownSourcePrefix(artifact) }
    val limit = window.limit
    SideEffect { window.presented(source, projection.total) }
    return remember(projection, limit) { if (limit == null) artifact.stableBlocks else projection.blocks(limit) }
}

@Composable
internal fun presentedPlainText(source: String): String {
    val window = LocalLiveTextSource.current ?: return source
    val limit = window.limit
    SideEffect { window.presented(source, source.length) }
    return if (limit == null) source else sourceTextPrefix(source, limit)
}
