package com.mine.mio.core.contentui.render

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.html.HtmlDisplaySanitizer
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Markdown 链接协议白名单与 HTML 显示清洗安全回归单测（纯 JVM）。
class MarkdownLinkAndHtmlSanitizerTest {

    @Test
    fun `sanitizeMarkdownLinkHref allows http, https, mailto and rejects relative or dangerous schemes`() {
        // 正例：合法外部协议放行
        assertEquals("https://example.com/docs?q=1", sanitizeMarkdownLinkHref("https://example.com/docs?q=1"))
        assertEquals("HTTP://example.org:8080/path", sanitizeMarkdownLinkHref("  HTTP://example.org:8080/path  "))
        assertEquals("mailto:hello@example.com", sanitizeMarkdownLinkHref("mailto:hello@example.com"))

        // 反例：相对路径、危险协议、空主机、控制字符一律拦截
        for (bad in listOf(
            "",
            "   ",
            "README.md",
            "./docs/guide.md",
            "../secret.txt",
            "/etc/passwd",
            "#heading",
            "javascript:alert(1)",
            "  JaVaScRiPt:alert(1)",
            "vbscript:msgbox(1)",
            "data:text/html,<script>alert(1)</script>",
            "file:///etc/passwd",
            "content://com.mine.mio/file",
            "intent://scan/#Intent;end",
            "https://",
            "https:///only-path",
            "mailto:",
            "https://example.com/\u0000bad",
        )) {
            assertNull(sanitizeMarkdownLinkHref(bad), "must reject unsafe or relative href: $bad")
        }
    }

    @Test
    fun `buildRenderedParagraph and safeOpenMarkdownUri neutralize unsafe links while preserving safe https links`() {
        val nodes = listOf(
            InlineNode.Link("https://example.com/ok", listOf(InlineNode.Text("Docs"))),
            InlineNode.Text(" "),
            InlineNode.Link("README.md", listOf(InlineNode.Text("Readme"))),
            InlineNode.Text(" "),
            InlineNode.Link("javascript:alert(1)", listOf(InlineNode.Text("Bad"))),
        )
        val rendered = buildRenderedParagraph(
            nodes = nodes,
            colorScheme = lightColorScheme(),
            textStyle = TextStyle.Default,
            htmlEnabled = false,
            backgroundLuminance = 1f,
            latexMeasurer = null,
            contentColor = Color.Black,
        )

        // 所有可读正文必须完整保留，不静默吞字
        assertEquals("Docs Readme Bad", rendered.text.text)

        // 仅合法 https 链接生成 LinkAnnotation.Url，相对链接与 javascript: 退化为纯文本无链接注解
        val links = rendered.text.getLinkAnnotations(0, rendered.text.length)
        assertEquals(1, links.size)
        val urlAnnotation = links.single().item as LinkAnnotation.Url
        assertEquals("https://example.com/ok", urlAnnotation.url)

        // safeOpenMarkdownUri 同样拒绝对相对/危险协议调用 openUri
        val opened = mutableListOf<String>()
        assertFalse(safeOpenMarkdownUri("README.md") { opened += it })
        assertFalse(safeOpenMarkdownUri("javascript:alert(1)") { opened += it })
        assertTrue(safeOpenMarkdownUri("https://example.com/ok") { opened += it })
        assertEquals(listOf("https://example.com/ok"), opened)
    }

    @Test
    fun `HtmlDisplaySanitizer strips javascript, vbscript, data html, and on-handlers from anchor and svg tags`() {
        val rawHtml = """
            <div>
              <a id="a-js" href="javascript:alert(1)" onclick="steal()">Click JS</a>
              <a id="a-tab" href="java&#x09;script:alert(2)">Click Tab</a>
              <a id="a-vbs" href="VbScRiPt:msgbox(1)">Click VBS</a>
              <a id="a-data" href="data:text/html,<script>alert(3)</script>">Click Data</a>
              <a id="a-ok" href="https://example.com/safe">Safe Link</a>
              <svg><a id="svg-bad" xlink:href="javascript:alert(4)" onload="x()"><text>Svg</text></a></svg>
            </div>
        """.trimIndent()
        val doc = Jsoup.parse(rawHtml)
        val report = HtmlDisplaySanitizer.sanitize(doc, rawHtml)

        assertFalse(report.fallback)
        // 反例：全部危险 href 与 on* 事件处理器均被剥离，同时保留正文文本
        for (id in listOf("a-js", "a-tab", "a-vbs", "a-data")) {
            val el = doc.getElementById(id)!!
            assertFalse(el.hasAttr("href"), "unsafe href must be stripped on #$id")
            assertFalse(el.hasAttr("onclick"), "onclick must be stripped on #$id")
            assertTrue(el.text().isNotBlank(), "anchor text must be preserved on #$id")
        }
        val svgAnchor = doc.getElementById("svg-bad")!!
        assertFalse(svgAnchor.hasAttr("xlink:href"))
        assertFalse(svgAnchor.hasAttr("onload"))

        // 正例：安全 https 链接保留 href
        val okAnchor = doc.getElementById("a-ok")!!
        assertEquals("https://example.com/safe", okAnchor.attr("href"))
    }
}
