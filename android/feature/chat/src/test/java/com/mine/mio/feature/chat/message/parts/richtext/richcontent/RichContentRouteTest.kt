package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// RichContentRoute 路由判定单测：语言归一 / Mermaid 门控与 HTML 源码/ 未知语言照旧源码卡。
class RichContentRouteTest {

    private fun decide(language: String, mermaid: Boolean = false) =
        RichContentRoute.decide(language, mermaidEnabled = mermaid)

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
        assertEquals(RichRoute.PlainCode, decide("mermaid", mermaid = false))
    }

    @Test
    fun htmlUsesSourceRegardlessOfMermaidSetting() {
        for (language in listOf("html", "htm", " HTML ")) {
            assertEquals(RichRoute.HtmlSource, decide(language))
            assertEquals(RichRoute.HtmlSource, decide(language, mermaid = true))
        }
    }

    @Test
    fun `未知语言保持普通源码块`() {
        assertEquals(RichRoute.PlainCode, decide("kotlin", mermaid = true))
        assertEquals(RichRoute.PlainCode, decide("", mermaid = true))
    }

    @Test
    fun `富内容外链协议白名单仅放行 http https mailto`() {
        for (allowed in listOf("http", "https", "mailto", "HTTPS", "MailTo")) {
            assertTrue(isAllowedRichExternalScheme(allowed), "scheme=$allowed")
        }
        for (blocked in listOf("javascript", "file", "content", "intent", "data", "", " ", null)) {
            assertFalse(isAllowedRichExternalScheme(blocked), "scheme=$blocked")
        }
    }
}
