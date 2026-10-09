package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 换行账本验收（台账 #33 问题三·第二轮，2026-10-10）：**源换行符 = 屏上行数，吸附式重分配**。
 * 常数来自 ParagraphLedgerProbe 实测：ST 惯用域（未知标签子树）逐字记账（文本尾·块前 raw−2，
 * 块间 n−1，容器首/尾单换行 = 0 = ST trim）；非 ST 域按浏览器/markdown 分段语义封顶 1 空行
 * （markdown 规范：任意条空行 = 一次分段；同时杜绝模板「好大的空白」复发）。
 * 核心不变量：保留的 br 一律**寄生在文本块内**（前块尾 / 后块头），绝不独立成块——
 * 独立成块的 `Paragraph("\n")` 占 2 个行盒，即实机「1 行变 2 行」的病灶。
 * flavour/parser 用线上真件（MarkdownMath internal，含段内 EOL→br 覆写）。
 */
class DisplayGapLedgerTest {

    /** 严格镜像生产序：换肤产物 → GFM → 字符串阶段摘 style → jsoup → 清洗。 */
    private fun run(content: String): Pair<Document, SanitizedDisplay> {
        val held = holdTrailingHalfTag(content)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        val stage = HtmlStyleExtractor.extract(html)
        val document = Jsoup.parse(stage.html)
        return document to HtmlDisplaySanitizer.sanitize(document, content, stage)
    }

    @Test
    fun `⑫ 未知标签内 1 个空行只渲染 1 个空行`() {
        // 真机形态：GFM 在块标签前**自带一个 \n**（源里 2 个 \n ⇒ 生成 3 个），1:1 转 br 会放大成 2 个空行
        val (document, _) = run("<game>\n第一段文字。\n\n第二段文字。\n</game>")
        assertTrue(
            document.body().select("br").size <= 2,
            "块级边界处的 br 串未收成一个：${document.body().html()}",
        )
        assertEquals(1, blankLinesBetween(document, "第一段文字", "第二段文字"), "空行被放大：${document.body().html()}")
    }

    @Test
    fun `⑬ markdown 段落块之间 1 个空行仍是 1 个空行`() {
        val (document, _) = run("<game>\n第一段文字。\n\n第二段文字。\n\n第三段文字。\n</game>")
        assertEquals(1, blankLinesBetween(document, "第一段文字", "第二段文字"), "空行被放大：${document.body().html()}")
        assertEquals(1, blankLinesBetween(document, "第二段文字", "第三段文字"), "空行被放大：${document.body().html()}")
    }

    @Test
    fun `⑭ 分隔线：上下各 1 个空行且成 hr`() {
        val (document, _) = run("<game>\n第一段文字。\n\n---\n\n第二段文字。\n</game>")
        assertTrue(document.selectFirst("hr") != null, "分隔线未成 hr：${document.body().html()}")
        // 源 = 1 空行 + 分隔线一行 + 1 空行 ⇒ 空行 2（分隔线自身占一行，不计入空行）
        assertEquals(
            2,
            blankLinesBetween(document, "第一段文字", "第二段文字"),
            "分隔线上下空行数不对：${document.body().html()}",
        )
    }

    @Test
    fun `⑭ 未知标签首尾换行不占行（ST trim）`() {
        val (document, _) = run("<game>\n第一段文字。\n\n第二段文字。\n</game>")
        val flow = renderFlow(document)
        assertFalse(flow.startsWith("\n"), "首行多出空行：${flow.replace("\n", "\\n")}")
        assertFalse(flow.endsWith("\n"), "末行多出空行：${flow.replace("\n", "\\n")}")
    }

    @Test
    fun `⑮ markdown 单空行 1 行；多空行 body 级封顶 1、ST 域逐字保留`() {
        val (m, _) = run("第一段。\n\n第二段。")
        assertEquals(1, blankLinesBetween(m, "第一段", "第二段"), "markdown 单空行：${m.body().html()}")
        val (a, _) = run("第一段。\n\n\n\n第二段。")
        // body 级：markdown 分段语义（任意条空行=一次分段）+ 模板膨胀空白防「好大的空白」
        assertEquals(1, blankLinesBetween(a, "第一段", "第二段"), "body 级多空行未封顶：${a.body().html()}")
        // ST 惯用域（未知标签子树）：源 4 个 \n = 3 空行，逐字保留（账本：raw=5 幻影 1 ⇒ 保留 3）
        val (b, _) = run("<game>\n第一段。\n\n\n\n第二段。\n</game>")
        assertEquals(3, blankLinesBetween(b, "第一段", "第二段"), "ST 域多空行未逐字保留：${b.body().html()}")
    }

    @Test
    fun `⑮ 吸附不变量：贴块边或容器边的 br 必寄生于文本块，绝不独立成块`() {
        listOf(
            "第一段。\n\n第二段。",
            "第一段。\n\n\n\n第二段。",
            "第一段文字。\n\n第二段文字。",
            "<game>\n第一段文字。\n\n第二段文字。\n\n第三段文字。\n</game>",
            "<game>\n第一段。\n\n---\n\n第二段。\n</game>",
            "<p>甲。</p><br><br><p>乙。</p>",
            "<game>\n<details>\n<summary>第X章</summary>\n\n第一段文字。\n\n第二段文字。\n\n</details>\n</game>",
        ).forEach { input ->
            val (document, _) = run(input)
            assertNoIsolatedBr(document, input)
        }
    }

    @Test
    fun `⑮ 流式增量稳定：尾部空行追加正文后不跳变`() {
        val (a, _) = run("第一段。\n\n")
        val linesA = renderFlow(a).split('\n')
        assertEquals(2, linesA.size, "尾部形态应为 段落+1 空行：${linesA}")
        val (b, _) = run("第一段。\n\n第二段。")
        val linesB = renderFlow(b).split('\n')
        assertEquals(linesA.size + 1, linesB.size, "追加一段只应多一行：${linesB}")
        assertEquals(linesA.last(), linesB[linesA.size - 1], "既有空行被改写：${linesB}")
    }

    /** 两侧皆块级/容器边的 br 段 = 独立成块（Paragraph("\n") 占 2 行盒）——必须为零。 */
    private fun assertNoIsolatedBr(document: Document, input: String) {
        val verbatim = setOf("pre", "code", "textarea")
        val offenders = StringBuilder()
        val containers = mutableListOf<Element>(document.body())
        document.body().allElements.filter { it.tagName().lowercase() !in verbatim }.forEach { containers.add(it) }
        containers.forEach { c ->
            val kids = c.childNodes()
            var i = 0
            while (i < kids.size) {
                if (kids[i] is Element && (kids[i] as Element).tagName() == "br") {
                    var j = i
                    while (j < kids.size && kids[j] is Element && (kids[j] as Element).tagName() == "br") j++
                    val beforeTexty = i > 0 && !(kids[i - 1] is Element && (kids[i - 1] as Element).tagName().lowercase() in HtmlDispatchBlockTags)
                    val afterTexty = j < kids.size && !(kids[j] is Element && (kids[j] as Element).tagName().lowercase() in HtmlDispatchBlockTags)
                    if (!beforeTexty && !afterTexty) offenders.appendLine("${c.tagName()}: br×${j - i} 两侧皆块/缘")
                    i = j
                } else {
                    i++
                }
            }
        }
        assertTrue(offenders.isEmpty(), "存在独立成块的 br：\n$offenders 输入=${input.take(60)}")
    }

    /**
     * 渲染等价文本流（与 [MarkdownText] / MarkdownTagBlock 的块分派同构，用于数空行）：
     * `<br>` 作为被 join 的子节点 ⇒ **恰好一行**（吸附形态：寄生 br = 1 行盒）；
     * 块级标签各自 join 成块；`hr` 占一行内容；其余容器（未知标签/行内）按行内拼接。
     */
    private fun flowText(node: Node): String = when (node) {
        is TextNode -> node.wholeText
        is Element -> when {
            node.tagName() == "br" -> ""
            node.tagName().lowercase() == "hr" -> "───"
            node.tagName().lowercase() in HtmlDispatchBlockTags || node.hasBlockChildren() ->
                node.childNodes().joinToString("\n") { flowText(it) }
            else -> node.childNodes().joinToString("") { flowText(it) }
        }

        else -> ""
    }

    private fun renderFlow(document: Document): String =
        document.body().childNodes().joinToString("\n") { flowText(it) }

    /** a 行与 b 行之间的可见空行数（不符/顺序反 ⇒ -1）。 */
    private fun blankLinesBetween(document: Document, a: String, b: String): Int {
        val lines = renderFlow(document).split('\n')
        val i = lines.indexOfFirst { it.contains(a) }
        val j = lines.indexOfLast { it.contains(b) }
        if (i < 0 || j < 0 || j <= i) return -1
        return lines.subList(i + 1, j).count { it.isBlank() }
    }
}