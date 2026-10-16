package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * HTML 空白语义验收（全局台账 #40，2026-10-16；接替 #39 原样渲染纪元的 VerbatimRenderSemanticsTest）：
 * 用户裁定「跟 rikkahub/MT 管理器一样」+ 真机修正「换行是内容」。断言来源：
 *  1. **markdown 软换行仍换行**（段内 EOL→br 管线不动）；2. **br 永生**（原位原数，#39 胜果保留）；
 *  3. **块级纯空白节点不渲染**（runNodes 整段丢弃）；4. **边缘空白 trim**（换副本，DOM=源真相不动）；
 *  5. **行内换行保真**（collapseText：\n=换行永不折空格、2+\n 封顶 1 空行、纯空格 run 折 1）。
 * 空行与块距全走样式（根 Column spacedBy 12dp），字符不再供给间距。
 * flavour/parser 用线上真件（MarkdownMath internal，含段内 EOL→br 覆写）。
 */
class HtmlWhitespaceSemanticsTest {

    /** 严格镜像生产序：GFM → 字符串阶段摘 style → jsoup → 清洗（#40 后清洗仍不碰空白，DOM=源真相）。 */
    private fun dom(content: String) = Jsoup.parse(
        HtmlStyleExtractor.extract(
            HtmlGenerator(content, parser.buildMarkdownTreeFromString(content), flavour).generateHtml(),
        ).html,
    )

    @Test
    fun `① markdown 软换行成 br·正文换行不受折叠影响`() {
        // 段内 EOL→br 覆写（BrOnParagraphEolProvider）在生成期就把正文换行转成 br——
        // 折叠机器吃不到它，这是 #39 修对的「标签内换行要生效」的保留通道
        val body = dom("行一\n行二").body()
        val p = body.children().first { it.tagName() == "p" }
        assertTrue(p.select("br").size >= 1, "段内换行应成 br：${body.html()}")
    }

    @Test
    fun `② br 永生·原位原数`() {
        val body = dom("<game>行一<br>行二</game>").body()
        assertEquals(1, body.select("br").size, "显式 br 一枚不增不减：${body.html()}")
        assertTrue(body.wholeText().contains("行一") && body.wholeText().contains("行二"), "正文不丢")
    }

    @Test
    fun `③ 纯空白 run 整段丢弃·块间换行是排版噪音`() {
        // div 两个块级子之间夹的 "\n  \n" 文本 → flush 时整 run 丢弃（不渲染、不占行）
        val blank = TextNode("\n  \n")
        assertTrue(HtmlWhitespace.runNodes(listOf(blank)).isEmpty(), "纯空白 run 应丢弃")
        // 混合 run（夹 span）里的空白部分仍在（trim 后），span 不丢
        val doc = Jsoup.parse("<div><span>❤</span></div>")
        val span = doc.body().selectFirst("span")!!
        val run = listOf(TextNode("\n  "), span, TextNode(" 100 \n"))
        val out = HtmlWhitespace.runNodes(run)
        assertEquals(3, out.size, "混合 run 不整段丢（span 保住）")
        assertEquals("❤", (out[1] as Element).wholeText(), "span 原样")
    }

    @Test
    fun `④ run 边缘 trim·换副本不动 DOM`() {
        val original = TextNode("\n  100\n")
        val out = HtmlWhitespace.runNodes(listOf(original))
        assertEquals("100", (out.single() as TextNode).wholeText, "边缘空白应削掉")
        assertEquals("\n  100\n", original.wholeText, "DOM 本尊不动（剥的是副本）")
    }

    @Test
    fun `⑤ Paragraph 边缘 trim·块的首尾不留空白`() {
        val nodes = listOf(TextNode("  文字  "))
        val out = HtmlWhitespace.trimEdges(nodes)
        assertEquals("文字", (out.single() as TextNode).wholeText)
        assertEquals("  文字  ", (nodes.single() as TextNode).wholeText, "原件不动")
        // 空白首节点削空后保留空串节点（Paragraph 的 annotated 空守卫兜底），无泄漏路径
        assertEquals("", (HtmlWhitespace.trimEdges(listOf(TextNode(" "), TextNode("x")))[0] as TextNode).wholeText)
    }

    @Test
    fun `⑥ 行内折算表·换行保真 + 空白 run 折叠`() {
        // 生产同款表达式（appendInline / MarkdownBlock 文本分支）：换行是内容永不折成空格
        listOf(
            "行一\n行二" to "行一\n行二", // 1 个 \n = 1 换行（换行保真，#38 原 bug 修正）
            "❤ +10\n  时间\n\n地点\n" to "❤ +10\n时间\n\n地点\n", // 缩进 run 并入换行、双换行=1 空行
            "行一\n\n\n\n行二" to "行一\n\n行二", // 连片空行封顶 1 空行（跟他们一样）
            "a  b \t c" to "a b c", // 纯空格 run 折 1（缩进噪音）
            "  " to " ", // 纯空白节点折单空格（块级再 trim ⇒ 不渲染）
            "文字\n" to "文字\n", // 行尾换行保留（块级 trim 收掉）
        ).forEach { (input, expected) ->
            assertEquals(expected, HtmlWhitespace.collapseText(input), "输入=[$input]")
        }
        // DOM 层原样不动（源真相）：wholeText 不被折算改写
        val raw = TextNode("行一\n  行二")
        HtmlWhitespace.collapseText(raw.wholeText)
        assertEquals("行一\n  行二", raw.wholeText)
    }

    @Test
    fun `⑧ 未知行内标签边界穿透·summary 上下空白削进标签内部`() {
        // 真机病灶（test-mc.md）：裸 <summary> 被 jsoup 收进 game 容器走 flushInline，run =
        // [T(\n\n), summary, T(\n\n\n)]——外层空白早被削空，脏的是 summary 内部首尾 \n（换行保真
        // 会把它渲染成段前/段后各 1 空行）。修法 = 边界 trim 穿入标签内部（深克隆副本）。
        val summary = Jsoup.parse("<summary>\n时间：夜\n</summary>").body().child(0)
        val run = listOf(TextNode("\n\n"), summary, TextNode("\n\n\n"))
        val out = HtmlWhitespace.runNodes(run)
        assertEquals("时间：夜", out.filterIsInstance<Element>().single().wholeText(), "内部首尾空白已削")
        assertEquals("\n时间：夜\n", summary.wholeText(), "DOM 本尊不动（削的是克隆副本）")
        // 嵌套链（span > b > 文本）同样穿透；br 链止步（永生）
        val nested = Jsoup.parse("<span><b>\n字\n</b></span>").body().child(0)
        assertEquals("字", (HtmlWhitespace.trimEdges(listOf(nested)).single() as Element).wholeText())
        val brFirst = Jsoup.parse("<summary><br>字</summary>").body().child(0)
        val brOut = HtmlWhitespace.trimEdges(listOf(brFirst)).single() as Element
        assertEquals(1, brOut.select("br").size, "边界是 br 则止步（永生）")
    }
}
