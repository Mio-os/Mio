package com.mine.mio.core.websandbox

import androidx.compose.material3.lightColorScheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SandboxThemeCss Fail-Closed 注入防护负向单测：
 * 拦截 CSS/HTML 标签闭合逃逸、分号声明注入、换行与 Unicode 行分隔符 JS 字符串逃逸。
 */
class SandboxThemeCssTest {

    @Test
    fun `sanitizeCssFontFamily 放行合法字体栈并拦截所有 CSS 与 HTML 注入载荷`() {
        assertEquals(
            "system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif",
            SandboxThemeCss.sanitizeCssFontFamily(
                "system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif",
                "sans-serif",
            ),
        )
        assertEquals(
            "ui-monospace, \"JetBrains Mono\", monospace",
            SandboxThemeCss.sanitizeCssFontFamily(
                "  ui-monospace, \"JetBrains Mono\", monospace  ",
                "monospace",
            ),
        )

        val maliciousPayloads = listOf(
            null,
            "",
            "   ",
            "</style><script>alert(1)</script>",
            "foo; background: red",
            "foo{background:red}",
            "Inter\nbody{display:none}",
            "Inter\rbackground:red",
            "Inter\n",
            "Inter\u2028alert(1)",
            "Inter\u2029alert(1)",
            "url(javascript:alert(1))",
        )
        for (payload in maliciousPayloads) {
            assertEquals(
                "sans-serif",
                SandboxThemeCss.sanitizeCssFontFamily(payload, "sans-serif"),
                "Malicious payload must fall back to sans-serif: $payload",
            )
            assertEquals(
                "monospace",
                SandboxThemeCss.sanitizeCssFontFamily(payload, "monospace"),
                "Malicious payload must fall back to monospace: $payload",
            )
        }
    }

    @Test
    fun `styleTag 与 applyScript 对恶意字体栈 Fail-Closed 回退且绝不输出未转义注入片段`() {
        val scheme = lightColorScheme()
        val htmlBreakout = "</style><script>alert(1)</script>"
        val cssBreakout = "foo; background: red"

        val tag = SandboxThemeCss.styleTag(
            scheme = scheme,
            dark = false,
            fontFamilyCss = htmlBreakout,
            codeFontFamilyCss = cssBreakout,
        )
        assertTrue(tag.contains("--font-sans:sans-serif"))
        assertTrue(tag.contains("--font-mono:monospace"))
        assertFalse(tag.contains("<script>"))
        assertFalse(tag.contains("alert(1)"))
        assertFalse(tag.contains("background: red"))

        val script = SandboxThemeCss.applyScript(
            scheme = scheme,
            dark = true,
            fontFamilyCss = "Inter\u2028');alert(1);//",
            codeFontFamilyCss = "Mono\n');alert(2);//",
        )
        assertTrue(script.contains("setProperty('--font-sans','sans-serif')"))
        assertTrue(script.contains("setProperty('--font-mono','monospace')"))
        assertFalse(script.contains("alert(1)"))
        assertFalse(script.contains("alert(2)"))
        assertFalse(script.contains('\n'))
        assertFalse(script.contains('\u2028'))
    }

    @Test
    fun `escapeJsSingleQuoted 完整转义反斜杠单引号与所有 JS 行终结符`() {
        val raw = "a\\b'c\nd\re\u2028f\u2029g"
        val escaped = SandboxThemeCss.escapeJsSingleQuoted(raw)
        assertEquals("a\\\\b\\'c\\nd\\re\\u2028f\\u2029g", escaped)
        assertFalse(escaped.contains('\n'))
        assertFalse(escaped.contains('\r'))
        assertFalse(escaped.contains('\u2028'))
        assertFalse(escaped.contains('\u2029'))
    }

    @Test
    fun `styleTag 与 applyScript 拒绝非有限或非正 borderWidthDp 并放行合法正值`() {
        val scheme = lightColorScheme()
        val invalidWidths = listOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN, 0f, -1f)
        for (invalid in invalidWidths) {
            val tag = SandboxThemeCss.styleTag(scheme = scheme, dark = false, borderWidthDp = invalid)
            assertFalse(tag.contains("--border-width-regular"), "Invalid borderWidthDp=$invalid must be omitted")
            assertFalse(tag.contains("Infinity") || tag.contains("NaN"))
            val script = SandboxThemeCss.applyScript(scheme = scheme, dark = false, borderWidthDp = invalid)
            assertFalse(script.contains("--border-width-regular"), "Invalid borderWidthDp=$invalid must be omitted in script")
        }
        val validTag = SandboxThemeCss.styleTag(scheme = scheme, dark = false, borderWidthDp = 2f)
        assertTrue(validTag.contains("--border-width-regular:2px"))
    }
}
