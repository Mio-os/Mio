package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * HTML 空白语义（全局台账 #40，2026-10-16 用户裁定「跟 rikkahub/MT 一样」；修订 #39 原样渲染——
 * #39 修对的三样全部保留：**br 永生**（显式 `<br>` 恒换行）、**markdown 软换行→换行**（EOL→br
 * 管线不动，AI 正文换行不受影响）、**守恒兜底/不吞字**；被修订的只有一条：结构性空白不再逐字渲染）。
 *
 * 语义 = 浏览器 `white-space: normal` 的**空白折半版**（2026-10-16 真机裁定修正：纯浏览器版把
 * 标签内 `\n` 也折成空格 = 请回 #38「换行变空格」原 bug——**换行是内容，一律保留**；被折叠的
 * 只有空白 run 本身，MT 管理器 WebView 预览同款观感、rikkahub 在 Compose 手写同款）：
 *  - **块级上下文的纯空白节点不渲染**——块间换行、消息首尾、卡片首尾的换行/缩进是排版噪音；
 *  - **行内换行保真**（`collapseText`：1 个 `\n` = 1 换行；2+ 个 `\n` 封顶 1 空行「双换行=1 空行」；
 *    纯空格/缩进 run 折 1 空格）——手写 HTML 里的多行卡保留多行、缩进噪音清掉；
 *  - **边缘空白 trim 且穿入未知行内元素**（2026-10-16 真机「summary 上下空两三行」补刀：边界
 *    走到 `<summary>` 这类不在块级分派集里的标签时，削其**内部**首/末文本节点——换深克隆副本，
 *    DOM 不动；块级子/br/img/代码族止步，各自语义自理）；
 *  - **块距全走样式**（根 Column spacedBy 12dp + hr 素线），字符不再供给间距。
 *
 * 文字字符仍逐字（守恒兜底盯着的正文一个不少）；代码块 `pre/code` 走 wholeText 原样通道不受本
 * 语义影响。纯函数 JVM 可测（HtmlWhitespaceSemanticsTest）。
 */
internal object HtmlWhitespace {

    private val WHITESPACE_RUN = Regex("""[ \t\r\n]+""")

    /// 边界走不进去的标签：br 永生（不许削）、img 无文本、行内代码族内容逐字（pre 在分派集里）
    private val EdgeOpaqueTags = setOf("br", "img", "code", "kbd", "samp", "tt")

    /**
     * 行内文本折算（生产表达式，appendInline/MarkdownBlock 文本分支共用）：
     * 每个极大空白 run 按其中的换行数定案——0 个 `\n` ⇒ 单空格（缩进/多空格折叠）；恰 1 个 ⇒
     * 1 换行（**换行保真**）；≥2 个 ⇒ `\n\n` 封顶 1 空行（双换行=1 空行，连片空行不再放大）。
     * 换行永不折成空格（#38 原 bug，真机 2026-10-16 复发即日修正）。
     */
    fun collapseText(raw: String): String = raw.replace(WHITESPACE_RUN) { run ->
        when (val newlines = run.value.count { it == '\n' }) {
            0 -> " "
            1 -> "\n"
            else -> "\n\n"
        }
    }

    /**
     * 行内 run（div 族容器 / li 体内连续行内节点，见 [HtmlBlockContainer]/MarkdownList 的
     * flushInline）合并进段落前的结算：**整 run 纯空白（且全是文本节点）⇒ 整段丢弃**；否则
     * [trimEdges] 削边缘（含穿入未知行内元素内部）。run 内部折算由 [collapseText] 完成。
     */
    fun runNodes(run: List<Node>): List<Node> {
        if (run.isEmpty()) return run
        if (run.all { it is TextNode } &&
            run.joinToString("") { (it as TextNode).wholeText }.isBlank()
        ) return emptyList()
        return trimEdges(run)
    }

    /**
     * [Paragraph] 入口默认：削首/尾边缘空白（块的首尾不留空白）。flushInline 的 run 已在
     * [runNodes] 处理过 ⇒ 调用方传 `trimEdges = false` 防双扣。DOM 不动（换副本）。
     *
     * 边界从外往里走：折空的文本节点跳过（真边界在更里面）；遇到未知行内元素（如裸 `<summary>`）
     * **穿进去**削其内部首/末文本节点（深克隆副本）；块级子（[HtmlDispatchBlockTags]）/ br / img /
     * 行内代码族止步——br 永生，块级与代码各有自己的通道。
     */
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
                    if (trimmed.length != raw.length) out[i] = TextNode(trimmed)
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

    /** 深克隆后削标签内部首个（或末个）文本节点的边缘；链上没文本或无可削 ⇒ null（保留原节点）。 */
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
        node.replaceWith(TextNode(trimmed))
        return copy
    }

    private fun isEdgeTransparent(element: Element): Boolean {
        val tag = element.tagName().lowercase()
        return tag !in EdgeOpaqueTags && tag !in HtmlDispatchBlockTags
    }
}
