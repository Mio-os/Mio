package com.mine.minechat.feature.chat.message.parts.richtext

import com.mine.minechat.feature.chat.message.MessageSelectionBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Clipboard representation of the display document, independent of the current page window. */
internal suspend fun wholeMarkdownSelectionText(body: MessageSelectionBody): String = withContext(Dispatchers.Default) {
    if (!body.markdownEnabled) return@withContext body.parts.joinToString("\n")
    val parts = mutableListOf<String>()
    for (source in body.parts) {
        val artifact = loadMarkdownArtifact(source, latex = body.latexEnabled)
        parts.appendMarkdownSelectionBlocks(artifact.blocks, artifact)
    }
    parts.joinToString("\n")
}

private fun MutableList<String>.appendMarkdownSelectionBlocks(nodes: List<Node>, artifact: MarkdownArtifact) {
    val inline = mutableListOf<Node>()
    fun flush() {
        HtmlWhitespace.runNodes(inline).selectionInlineText(artifact).takeIf { it.isNotBlank() }?.let(::add)
        inline.clear()
    }
    for (node in nodes) {
        if (node !is Element || node.normalName() !in ClipboardBlockTags) {
            inline += node
            continue
        }
        flush()
        when (node.normalName()) {
            "pre" -> add((artifact.codeBlocks[node] ?: markdownCodeSource(node)).code)
            "table" -> (artifact.tables[node] ?: buildTableModel(node))?.cells?.forEach { cell ->
                HtmlWhitespace.trimEdges(cell.nodes).selectionInlineText(artifact).takeIf { it.isNotBlank() }?.let(::add)
            }
            "ul", "ol" -> node.children().filter { it.normalName() == "li" }.forEachIndexed { index, item ->
                add(if (node.normalName() == "ol") "${index + 1}. " else "• ")
                appendMarkdownSelectionBlocks(item.childNodes(), artifact)
            }
            else -> appendMarkdownSelectionBlocks(node.childNodes(), artifact)
        }
    }
    flush()
}

private val ClipboardBlockTags = HtmlDispatchBlockTags + setOf("summary", "li", "section", "article")

private fun List<Node>.selectionInlineText(artifact: MarkdownArtifact): String = buildString {
    for (node in this@selectionInlineText) {
        when (node) {
            is TextNode -> append(restoreMarkdownSelectionMath(HtmlWhitespace.collapseText(node.wholeText), artifact.formulas))
            is Element -> when (node.normalName()) {
                "br" -> append('\n')
                "img" -> Unit
                "code", "kbd", "samp", "tt" -> append(node.wholeText())
                else -> append(node.childNodes().selectionInlineText(artifact))
            }
        }
    }
}
