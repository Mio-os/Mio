package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [RichContentRoute] 路由判定单测（方案 §3.2）：语言归一 / 双开关门控（A 门 mermaid、B 门代码块 HTML——
 * 互相独立，坑点 #15）/ 未知语言照旧。协调器可用性与块序号缺位的降级由调用侧判（见
 * MarkdownCodeBlockElement），此处只钉纯函数面。
 */
class RichContentRouteTest {

    private fun decide(language: String, mermaid: Boolean = false, richHtml: Boolean = false) =
        RichContentRoute.decide(language, mermaidEnabled = mermaid, richHtmlEnabled = richHtml)

    // ===== 语言归一 =====

    @Test
    fun `html 与 htm 与大小写与空白归一为 html`() {
        assertEquals("html", RichContentRoute.normalize("html"))
        assertEquals("html", RichContentRoute.normalize("htm"))
        assertEquals("html", RichContentRoute.normalize(" HTML "))
        assertEquals("html", RichContentRoute.normalize("Htm"))
    }

    @Test
    fun `mermaid 归一（含大小写空白）`() {
        assertEquals("mermaid", RichContentRoute.normalize("mermaid"))
        assertEquals("mermaid", RichContentRoute.normalize(" Mermaid "))
    }

    @Test
    fun `其余语言不归一`() {
        for (lang in listOf("kotlin", "svg", "plaintext", "", "json", "html5", "mermaidjs")) {
            assertEquals(null, RichContentRoute.normalize(lang), "lang=$lang")
        }
    }

    // ===== 门控 =====

    @Test
    fun `mermaid 门开走 A 类`() {
        assertEquals(RichRoute.Rich("mermaid"), decide("mermaid", mermaid = true))
    }

    @Test
    fun `mermaid 门关照旧源码卡`() {
        assertEquals(RichRoute.PlainCode, decide("mermaid", mermaid = false, richHtml = true))
    }

    @Test
    fun `代码块 HTML 门开走 B 类`() {
        assertEquals(RichRoute.Rich("html"), decide("htm", richHtml = true))
    }

    @Test
    fun `代码块 HTML 门关照旧（正文白名单门不代管，坑点 15）`() {
        assertEquals(RichRoute.PlainCode, decide("html", mermaid = true, richHtml = false))
    }

    @Test
    fun `两门互换不开（门与语言错位）`() {
        assertEquals(RichRoute.PlainCode, decide("mermaid", richHtml = true))
        assertEquals(RichRoute.PlainCode, decide("html", mermaid = true))
    }

    @Test
    fun `未知语言无视两门照旧`() {
        assertEquals(RichRoute.PlainCode, decide("kotlin", mermaid = true, richHtml = true))
        assertEquals(RichRoute.PlainCode, decide("", mermaid = true, richHtml = true))
    }
}
