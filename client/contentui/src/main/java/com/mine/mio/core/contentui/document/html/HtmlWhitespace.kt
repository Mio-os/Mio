package com.mine.mio.core.contentui.document.html

import com.mine.mio.core.contentui.render.HtmlDispatchBlockTags

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// HTML 空白语义（渲染层）：浏览器 white-space:normal 的空白折半版——块级上下文的纯空白节点
// 不渲染、行内换行保真（换行不折成空格）、边缘空白 trim 且穿入未知行内元素、块距全走样式。
// br 永生；代码块走 wholeText 原样通道不受影响；纯函数 JVM 可测。
object HtmlWhitespace {

    private val WHITESPACE_RUN = Regex("""[ \t\r\n]+""")

    /// 边界走不进去的标签：br 永生（不许削）、img 无文本、行内代码族内容逐字（pre 在分派集里）
    private val EdgeOpaqueTags = setOf("br", "img", "code", "kbd", "samp", "tt")

    // 行内文本折算（appendInline/MarkdownBlock 文本分支共用）：每个极大空白 run 按其中换行数定案——
    // 0 个 \n 折 1 空格、恰 1 个保 1 换行、≥2 个封顶 1 空行；换行永不折成空格。
    fun collapseText(raw: String): String = raw.replace(WHITESPACE_RUN) { run ->
        when (val newlines = run.value.count { it == '\n' }) {
            0 -> " "
            1 -> "\n"
            else -> "\n\n"
        }
    }

    // 行内 run 合并进段落前的结算：整 run 纯空白（且全是文本节点）⇒ 整段丢弃；否则 trimEdges 削边缘。
    fun runNodes(run: List<Node>): List<Node> {
        if (run.isEmpty()) return run
        if (run.all { it is TextNode } &&
            run.joinToString("") { (it as TextNode).wholeText }.isBlank()
        ) return emptyList()
        return trimEdges(run)
    }

    // 削首/尾边缘空白（块的首尾不留空白）；边界从外往里走，遇到未知行内元素穿进去削其内部
    // 首/末文本节点（深克隆副本，DOM 不动）；块级子/br/img/行内代码族止步。
    fun trimEdges(nodes: List<Node>): List<Node> {
        if (nodes.isEmpty()) return nodes
        return trimEdge(trimEdge(nodes, leading = true), leading = false)
    }

    private fun trimEdge(nodes: List<Node>, leading: Boolean): List<Node> {
        val out = nodes.toMutableList()
        val order = if (leading) out.indices else out.indices.reversed()
        for (i in order) {
            when (val node = out[i]) {
                is TextNode -> {
                    val raw = node.wholeText
                    val trimmed = if (leading) raw.trimStart() else raw.trimEnd()
                    if (trimmed.isEmpty()) {
                        out[i] = TextNode("") // 折空 → 真边界在更里面，继续走
                        continue
                    }
                    if (trimmed.length != raw.length) out[i] = node.clone().text(trimmed)
                    return out.toList()
                }

                is Element -> {
                    if (!isEdgeTransparent(node)) return out.toList()
                    out[i] = trimElementEdge(node, leading) ?: return out.toList()
                    return out.toList()
                }

                else -> return out.toList()
            }
        }
        return out.toList()
    }

    // 深克隆后削标签内部首个（或末个）文本节点的边缘；链上没文本或无可削 ⇒ null（保留原节点）。
    private fun trimElementEdge(element: Element, leading: Boolean): Element? {
        val copy = element.clone()
        var node: Node = copy
        while (node is Element && isEdgeTransparent(node)) {
            if (node.childNodeSize() == 0) return null
            node = if (leading) node.childNode(0) else node.childNode(node.childNodeSize() - 1)
        }
        if (node !is TextNode) return null
        val raw = node.wholeText
        val trimmed = if (leading) raw.trimStart() else raw.trimEnd()
        if (trimmed.length == raw.length) return null
        node.replaceWith(node.clone().text(trimmed))
        return copy
    }

    private fun isEdgeTransparent(element: Element): Boolean {
        val tag = element.tagName().lowercase()
        return tag !in EdgeOpaqueTags && tag !in HtmlDispatchBlockTags
    }
}
