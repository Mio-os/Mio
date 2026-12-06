package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.document.html.HtmlDisplaySanitizer
import com.mine.mio.core.contentui.document.html.HtmlStyleExtractor
import com.mine.mio.core.contentui.document.html.HtmlWhitespace
import com.mine.mio.core.contentui.document.html.SanitizedDisplay
import com.mine.mio.core.contentui.document.flavour
import com.mine.mio.core.contentui.document.holdTrailingHalfTag
import com.mine.mio.core.contentui.document.parser
import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 显示端清洗验收：把 AI 原生输出/正则替换产物的各种形态喂进真链路（GFM → jsoup → [HtmlDisplaySanitizer]），
// 断言文本守恒、CSS/JS 噪声不当正文、未闭合标签吞掉的正文保住、空白原样不碰。
class DisplaySanitizeTest {

    // 线上渲染输入的真形态（严格镜像生产序）：换肤产物 → GFM → 字符串阶段摘 style → jsoup → 清洗
    private fun run(content: String): Pair<Document, SanitizedDisplay> {
        val held = holdTrailingHalfTag(content)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        val stage = HtmlStyleExtractor.extract(html)
        val document = Jsoup.parse(stage.html)
        return document to HtmlDisplaySanitizer.sanitize(document, content, stage)
    }

    private fun bodyText(document: Document): String = document.body().wholeText()

    private fun assertConserved(content: String, vararg mustContain: String) {
        val (document, display) = run(content)
        mustContain.forEach {
            assertTrue(bodyText(document).contains(it), "正文丢失：缺「$it」；可见=${bodyText(document).take(120)}")
        }
        assertFalse(display.fallback, "误判守恒失配：$display")
        assertTrue(
            display.expectedText - display.visibleText <= 300 || display.visibleText * 3 >= display.expectedText,
            "文本守恒不足：visible=${display.visibleText} expected=${display.expectedText}",
        )
    }

    @Test
    fun `① AI 原生 markdown 文本不丢`() {
        assertConserved("**粗体**与*斜体*\n\n- 甲\n- 乙\n\n```kotlin\nval a = 1\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |", "粗体", "甲", "val a", "1")
    }

    @Test
    fun `② AI 原生结构标签不丢`() {
        assertConserved("<div><h2>标题</h2><ul><li>甲</li><li>乙</li></ul><p>段落</p></div>", "标题", "甲", "段落")
    }

    @Test
    fun `③ AI 原生未知标签不丢且换行成 br`() {
        val (document, _) = run("<game>第一行\n第二行</game>")
        val text = bodyText(document)
        assertTrue(text.contains("第一行") && text.contains("第二行"), "未知标签正文丢失：$text")
        assertTrue(
            document.body().select("br").size >= 1,
            "段内换行应成 br（EOL→br 管线，#40 折叠语义下的正文换行通道）：${text.replace("\n", "\\n")}",
        )
    }

    @Test
    fun `④ AI 原生 details 折叠不丢`() {
        assertConserved("<details><summary>小猫之神的留言</summary>喵呜~欢迎信徒</details>", "小猫之神的留言", "喵呜~欢迎信徒")
    }

    @Test
    fun `⑤ 原生 style 提 CSS 且不当正文`() {
        val (document, display) = run("<style>.card{color:red}</style><p>正文在此</p>")
        assertTrue(display.css.any { it.contains("color:red") }, "CSS 未提取：${display.css}")
        assertFalse(bodyText(document).contains("color:red"), "CSS 被当正文渲染了")
        assertTrue(bodyText(document).contains("正文在此"))
    }

    @Test
    fun `⑥ 正则替换产物 裸片段`() {
        assertConserved(
            "<style>.x{color:blue}</style><details><summary>折叠栏</summary>留言正文</details><options>选项</options>",
            "折叠栏", "留言正文", "选项",
        )
    }

    @Test
    fun `⑦ 正则替换产物 整份 HTML 文档（面板）`() {
        val panel = "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">" +
            "<title>选项栏</title><style>.panel{margin:0}</style></head>" +
            "<body><section><h2>请选择</h2><p>选项正文在此</p></section></body></html>"
        assertConserved("前言正文\n\n$panel", "前言正文", "选项正文在此")
        // 整份 HTML 文档：本管线 GFM 产物自带 <body>，嵌套 html/head 被 HTML5 解析器忽略、内容落 body，
        // 因此 title 文本与面板结构都必须照样保住（ST 侧 = DOMPurify 剥壳留文本）
        assertConserved(panel, "选项栏", "请选择", "选项正文在此")
        val (_, display) = run(panel)
        assertTrue(display.css.any { it.contains("margin:0") }, "面板 CSS 未提取：${display.css}")
    }

    @Test
    fun `⑧ 纯文本替换不掉字`() {
        assertConserved("普通叙述文，没有任何标签。", "普通叙述文")
    }

    @Test
    fun `⑨ 不配平：未闭合 title 吞正文必须保住`() {
        val story = "薄雾像是一层未被揉碎的丝棉，平铺在看不见尽头的浅金色虚空之中。"
        assertConserved("<html><head><title>小猫之神\n${story.repeat(6)}", story.take(12))
    }

    @Test
    fun `⑨ 不配平：未闭合 style 吞正文必须保住`() {
        val story = "云海以极缓的幅度微微起伏，偶尔翻起几个泛着淡紫色的气泡。"
        val (document, display) = run("<style>body{color:red}\n${story.repeat(4)}")
        assertTrue(
            display.anomalies.any { it.startsWith("style-unclosed") || it.startsWith("style-kept") },
            "未闭合 style 未保留：${display.anomalies}",
        )
        assertTrue(bodyText(document).contains(story.take(12)), "被吞正文丢失")
        assertFalse(display.fallback)
    }

    @Test
    fun `⑨ 闭合 script 源码不显示也不误判守恒`() {
        val (document, display) = run("<script>var secret = 1;</script><p>可见正文</p>")
        assertFalse(bodyText(document).contains("secret"), "JS 源码漏成正文")
        assertTrue(bodyText(document).contains("可见正文"))
        assertFalse(display.fallback, "闭合 script 不应触发守恒失配：$display")
    }

    @Test
    fun `⑩ 模板空白不放大且正文不丢（#40）`() {
        val content = "<style>.card{color:red}</style>\n\n   \n\n<p>正文一</p>\n\n\n   \n\n<p>正文二</p>\n\n"
        val (document, display) = run(content)
        // #40 HTML 空白语义：清洗器仍不碰空白（DOM=源真相，守恒依据）；「模板空白不得放大成
        // 大段空行」由渲染层保证（HtmlWhitespace：纯空白节点不渲染 + text() 折叠 + trim）
        val text = bodyText(document)
        assertTrue(text.contains("正文一") && text.contains("正文二"), "正文丢失：$text")
        assertFalse(display.fallback, "不应误判守恒失配：$display")
        assertFalse(text.contains("color:red"), "CSS 被当正文")
    }

    @Test
    fun `⑪ 代码块内空白原样保留`() {
        val (document, _) = run("```\nline1\n\n\nline4\n```")
        val code = document.selectFirst("pre")?.wholeText() ?: ""
        assertTrue(code.contains("line1\n\n\nline4"), "代码块空白被折叠：${code.replace("\n", "\\n")}")
    }

    @Test
    fun `⑪ 巨型 style 之后的正文不得被解析器吞掉`() {
        val css = ".panel{color:#fff;font-family:'Noto Serif SC';margin:0;padding:12px}".repeat(1200)
        val content = "<style>$css</style>\n\n<p>云海以极缓的幅度微微起伏，偶尔翻起几个泛着淡紫色的气泡。</p>\n" +
            "<details><summary>小猫之神 - 折叠栏</summary>吾乃小猫之神，听候你的祈愿。</details>"
        val (document, display) = run(content)
        assertTrue(display.css.sumOf { it.length } > 40_000, "巨型 CSS 未提取：${display.css.map { it.length }}")
        assertFalse(display.fallback, "不应触发兜底：$display")
        val text = bodyText(document)
        assertTrue(text.contains("泛着淡紫色的气泡"), "正文被吞：${text.take(120)}")
        assertTrue(text.contains("吾乃小猫之神"), "正文被吞：${text.take(120)}")
        assertFalse(text.contains("font-family"), "CSS 漏成正文")
    }

    @Test
    fun `⑪ 兜底纯文本不留空壳行`() {
        val text = HtmlDisplaySanitizer.plainText("<p>第一段</p>\n\n\n\n<p>第二段</p>\n\n   \n\n<p>第三段</p>")
        assertFalse(text.contains("\n\n"), "兜底文本仍有空行：${text.replace("\n", "\\n")}")
        assertTrue(text.contains("第一段") && text.contains("第三段"), "兜底丢字：$text")
    }

    @Test
    fun `守恒兜底：文档空而源串有正文 ⇒ fallback`() {
        val display = HtmlDisplaySanitizer.sanitize(Jsoup.parse(""), "<p>${"正文".repeat(200)}</p>")
        assertTrue(display.fallback, "兜底未触发：$display")
        assertTrue(display.anomalies.any { it.startsWith("conserve-fallback") })
    }

    @Test
    fun `拆片形态不崩溃且 br 原位原数（闪退回归 × br 永生）`() {
        // 闪退形态的输入；#39 后拆片/折算机器不存在——同输入下：不崩溃、正文逐字、
        // 源里的 br 元素**原位原数**（不删、不增、不搬——「只要有 BR 标签它就是换行」）
        val source = "<game>第一行\n第二行<br>\n\n</game>"
        val document = Jsoup.parse(source)
        val display = HtmlDisplaySanitizer.sanitize(document, source)
        assertFalse(display.fallback, "不应触发守恒兜底：$display")
        val text = bodyText(document)
        assertTrue(text.contains("第一行\n第二行"), "正文换行未逐字：${text.replace("\n", "\\n")}")
        assertEquals(1, document.body().select("br").size, "br 数量应与源一致：${document.body().html()}")
    }
}
