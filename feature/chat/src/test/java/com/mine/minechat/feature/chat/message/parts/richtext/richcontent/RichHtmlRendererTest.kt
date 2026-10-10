package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RichHtmlRenderer] 块级翻译器单测（台账 T9）：树形状断言（JVM 零 UI）。
 *
 * 覆盖面 = §3.5 核心行为：块结构分派 / 行内白名单累并 / 剥壳保内容 /
 * 噪声防御跳过 / 空白语义归一（pre 例外）/ 坏文档 jsoup 纠错出「尽力树」。
 */
class RichHtmlRendererTest {

    private fun translate(html: String): List<RichHtmlBlock> = RichHtmlRenderer.translate(html)

    private fun paragraph(html: String): RichHtmlBlock.Paragraph =
        translate(html).single() as RichHtmlBlock.Paragraph

    private fun runsOf(html: String): List<RichTextRun> = paragraph(html).runs

    @Test
    fun `段落与嵌套容器结构`() {
        val blocks = translate("<div><section><p>甲</p></section><p>乙</p></div>")
        val outer = blocks.single() as RichHtmlBlock.Container
        val section = outer.children[0] as RichHtmlBlock.Container
        val p = section.children.single() as RichHtmlBlock.Paragraph
        assertEquals("甲", p.runs.single().text)
        val p2 = outer.children[1] as RichHtmlBlock.Paragraph
        assertEquals("乙", p2.runs.single().text)
    }

    @Test
    fun `行内样式嵌套累并为扁平 run`() {
        // b 内三段文本节点（粗 / 粗斜 / 纯粗）各自成 run，样式按嵌套深度累并
        val runs = runsOf("<p>前<b>粗<i>粗斜</i>纯粗</b>尾</p>")
        assertEquals(5, runs.size)
        assertEquals("前", runs[0].text)
        assertEquals("粗", runs[1].text)
        assertTrue(runs[1].style.bold && !runs[1].style.italic)
        assertTrue(runs[2].let { it.text == "粗斜" && it.style.bold && it.style.italic })
        assertEquals("纯粗", runs[3].text)
        assertTrue(runs[3].style.bold && !runs[3].style.italic)
        assertEquals("尾", runs[4].text)
    }

    @Test
    fun `行内白名单全档位`() {
        val runs = runsOf(
            "<p><u>下</u><ins>划</ins><s>删</s><del>线</del><code>码</code>" +
                "<mark>亮</mark><small>小</small><big>大</big><sub>下标</sub><sup>上标</sup>" +
                "<font color=\"#ff0000\">红</font><a href=\"https://x\">链</a></p>",
        )
        assertEquals(12, runs.size)
        assertTrue(runs[0].style.underline && runs[1].style.underline)
        assertTrue(runs[2].style.strike && runs[3].style.strike)
        assertTrue(runs[4].style.code)
        assertTrue(runs[5].style.mark)
        assertEquals(RichHtmlSize.Small, runs[6].style.size)
        assertEquals(RichHtmlSize.Big, runs[7].style.size)
        assertEquals(RichHtmlSize.Sub, runs[8].style.size)
        assertEquals(RichHtmlSize.Sup, runs[9].style.size)
        assertEquals("#ff0000", runs[10].style.color)
        assertEquals("https://x", runs[11].style.link)
    }

    @Test
    fun `白名单外行内标签剥壳保内容`() {
        val runs = runsOf("<p><span>字</span>尾<foo>自定</foo></p>")
        assertEquals(listOf("字", "尾", "自定"), runs.map { it.text })
        assertTrue(runs.all { !it.style.bold && it.style.color == null })
    }

    @Test
    fun `白名单外块级标签当透明容器`() {
        val blocks = translate("<foo><p>内文</p></foo>")
        val container = blocks.single() as RichHtmlBlock.Container
        assertEquals("内文", (container.children.single() as RichHtmlBlock.Paragraph).runs.single().text)
    }

    @Test
    fun `script 与 style 与媒体噪声防御跳过`() {
        val blocks = translate("<div><script>alert(1)</script><style>.a{}</style><img src=\"x\"/></div>")
        assertTrue(blocks.isEmpty())
    }

    @Test
    fun `整份文档模板 head 丢弃 body 保留`() {
        val blocks = translate(
            "<!DOCTYPE html><html><head><title>题</title><meta charset=\"utf-8\"/><style>body{}</style></head>" +
                "<body><p>正文</p></body></html>",
        )
        assertEquals("正文", (blocks.single() as RichHtmlBlock.Paragraph).runs.single().text)
    }

    @Test
    fun `空白语义归一 块间空白节点丢弃 行内折叠单空格`() {
        // 块间空白节点（div 与 p 之间的换行缩进）丢弃；行内连续空白（无标签分隔 = 单文本节点）折叠单空格
        val runs = (translate("<div>\n  <p>词一   词二\n\t词三</p>\n</div>").single()
            as RichHtmlBlock.Container).children.single().let { it as RichHtmlBlock.Paragraph }.runs
        assertEquals(listOf("词一 词二 词三"), runs.map { it.text })
    }

    @Test
    fun `段首尾去空白与空段落丢弃`() {
        assertTrue(translate("<p>   </p>").isEmpty())
        assertTrue(translate("<div>  \n </div>").isEmpty())
        val runs = runsOf("<p>\n  段落  \n</p>")
        assertEquals("段落", runs.single().text)
    }

    @Test
    fun `列表结构 ordered 与 items`() {
        val blocks = translate("<ul><li>一</li><li><b>二</b></li><li>三</li></ul>")
        val list = blocks.single() as RichHtmlBlock.ListBlock
        assertEquals(3, list.items.size)
        assertEquals(false, list.ordered)
        assertTrue(list.items[1].single().style.bold)
        val ordered = translate("<ol><li>仅一</li></ol>").single() as RichHtmlBlock.ListBlock
        assertTrue(ordered.ordered)
    }

    @Test
    fun `嵌套列表内容行内化保内容`() {
        val blocks = translate("<ul><li>外<ul><li>内一</li><li>内二</li></ul></li></ul>")
        val list = blocks.single() as RichHtmlBlock.ListBlock
        val text = list.items.single().joinToString("") { it.text }
        assertEquals("外内一内二", text.replace(" ", ""))
        assertTrue(text.contains("外") && text.contains("内一") && text.contains("内二"))
    }

    @Test
    fun `标题档位 h1 至 h6`() {
        for (level in 1..6) {
            val heading = translate("<h$level>题$level</h$level>").single() as RichHtmlBlock.Heading
            assertEquals(level, heading.level)
            assertEquals("题$level", heading.runs.single().text)
        }
    }

    @Test
    fun `hr 与 pre 逐字保留换行`() {
        assertEquals(RichHtmlBlock.Divider, translate("<hr/>").single())
        val pre = translate("<pre>line1\n  line2\t\ttab</pre>").single() as RichHtmlBlock.Preformatted
        assertEquals("line1\n  line2\t\ttab", pre.text)
        assertTrue(!pre.code)
        val preCode = translate("<pre><code>x = 1</code></pre>").single() as RichHtmlBlock.Preformatted
        assertTrue(preCode.code)
    }

    @Test
    fun `表格行列结构与 header 判定`() {
        val blocks = translate(
            "<table><thead><tr><th>列一</th><th>列二</th></tr></thead><tbody>" +
                "<tr><td>甲</td><td>乙</td></tr></tbody></table>",
        )
        val table = blocks.single() as RichHtmlBlock.Table
        assertEquals(2, table.rows.size)
        assertTrue(table.rows[0].header)
        assertEquals(listOf("列一", "列二"), table.rows[0].cells.map { it.single().text })
        assertTrue(!table.rows[1].header)
        assertEquals(listOf("甲", "乙"), table.rows[1].cells.map { it.single().text })
    }

    @Test
    fun `br 翻译为换行 run 且流离块级 br 丢弃`() {
        val runs = runsOf("<p>行一<br/>行二</p>")
        assertEquals(listOf("行一", "\n", "行二"), runs.map { it.text })
        assertTrue(translate("<div>甲<br/>乙</div>").isNotEmpty()) // br 在行内上下文照常生效
    }

    @Test
    fun `坏文档 jsoup 纠错出尽力树`() {
        val blocks = translate("<div><p>未闭合<b>加粗</i></p></span>")
        val container = blocks.single() as RichHtmlBlock.Container
        val runs = (container.children.single() as RichHtmlBlock.Paragraph).runs
        assertEquals("未闭合加粗", runs.joinToString("") { it.text })
    }

    @Test
    fun `空串与纯空白产出空树`() {
        assertTrue(translate("").isEmpty())
        assertTrue(translate("   \n\t  ").isEmpty())
    }

    @Test
    fun `body 直下裸文本为 TextBlock`() {
        val blocks = translate("裸文字")
        val text = blocks.single() as RichHtmlBlock.TextBlock
        assertEquals("裸文字", text.runs.single().text)
        assertNull(text.runs.single().style.link)
    }

    // ===== T10：CSS 子集与视图态 =====

    @Test
    fun `style 属性落块样式`() {
        val blocks = translate("""<div style="background:#eee;border-radius:8px;padding:12px"><p>好感度 <b>50</b></p></div>""")
        val container = blocks.single() as RichHtmlBlock.Container
        val css = container.css!!.normal
        assertEquals(RichCssBackground.Solid("#eee"), css.background)
        assertEquals(8f, css.borderRadiusPx)
        assertEquals(12f, css.paddingPx?.top)
    }

    @Test
    fun `style 块规则命中与元素移除`() {
        val blocks = translate(
            "<style>.card{background:#fdd;color:crimson}</style>" +
                "<div class=\"card\">卡内文字</div>",
        )
        // style 元素不当内容（树里只剩 div）；class 规则命中
        val container = blocks.single() as RichHtmlBlock.Container
        val css = container.css!!.normal
        assertEquals(RichCssBackground.Solid("#fdd"), css.background)
        assertEquals("crimson", css.color)
        assertEquals("卡内文字", (container.children.single() as RichHtmlBlock.TextBlock).runs.single().text)
    }

    @Test
    fun `style 属性覆盖规则表同字段`() {
        val blocks = translate(
            "<style>.c{color:blue}</style><p class=\"c\" style=\"color:red\">字</p>",
        )
        val p = blocks.single() as RichHtmlBlock.Paragraph
        assertEquals("red", p.css!!.normal.color)
    }

    @Test
    fun `hover 规则进按压态`() {
        val blocks = translate(
            "<style>.btn{background:#999}.btn:hover{background:#333}</style>" +
                "<div class=\"btn\">按钮</div>",
        )
        val container = blocks.single() as RichHtmlBlock.Container
        val pressed = container.css!!.pressed!!
        val pressedBg = pressed.background as RichCssBackground.Solid
        val normalBg = container.css!!.normal.background as RichCssBackground.Solid
        assertEquals("#333", pressedBg.color)
        assertEquals("#999", normalBg.color)
    }

    @Test
    fun `details summary 翻译与 open 初值`() {
        val blocks = translate("<details><summary>标题</summary><p>体内</p></details>")
        val details = blocks.single() as RichHtmlBlock.Details
        assertEquals("标题", details.summary.single().text)
        assertEquals(1, details.children.size)
        assertTrue(!details.open)

        val openDetails = translate("<details open><summary>开</summary><p>体</p></details>")
            .single() as RichHtmlBlock.Details
        assertTrue(openDetails.open)

        // 无 summary：折叠头空、体照常
        val noSummary = translate("<details><p>只有体</p></details>").single() as RichHtmlBlock.Details
        assertTrue(noSummary.summary.isEmpty())
        assertEquals(1, noSummary.children.size)
    }

    @Test
    fun `行内 style 属性通道`() {
        val runs = runsOf("""<p><span style="color:#f00;font-size:1.5em;font-weight:bold">字</span>尾</p>""")
        val styled = runs[0]
        assertEquals("#f00", styled.style.color)
        assertEquals(1.5f, styled.style.fontSizeEm)
        assertTrue(styled.style.bold)
        assertEquals("尾", runs[1].text)

        val bgRuns = runsOf("""<p><span style="background-color:yellow">底</span></p>""")
        assertEquals("yellow", bgRuns.single().style.background)
    }

    @Test
    fun `行内渐变悬崖不进`() {
        val runs = runsOf("""<p><span style="background:linear-gradient(to right,#f00,#0f0)">字</span></p>""")
        assertNull(runs.single().style.background) // 行内渐变无落点 = 丢弃保字
        assertEquals("字", runs.single().text)
    }

    @Test
    fun `子集悬崖降级 丢样式保内容`() {
        // 全子集外样式：块照翻、css 无视觉效果、文字一个不少（D13：背景色没了字还在）
        val blocks = translate("""<div style="position:fixed;display:grid;margin:8px"><p>正文保住</p></div>""")
        val container = blocks.single() as RichHtmlBlock.Container
        assertTrue(container.css == null || !container.css.normal.hasVisuals())
        assertEquals("正文保住", (container.children.single() as RichHtmlBlock.Paragraph).runs.single().text)
    }
}
