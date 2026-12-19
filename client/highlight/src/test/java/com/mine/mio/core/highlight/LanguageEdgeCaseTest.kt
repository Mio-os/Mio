package com.mine.mio.core.highlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// JavaScript 单引号/转义反引号模板串与 Rust 多井号原始串词法回归单测。
class LanguageEdgeCaseTest {

    private val highlighter = CodeHighlighter()

    private fun assertRoundTrip(language: String, code: String) {
        val tokens = highlighter.highlight(code, language)
        assertEquals(code, tokens.joinToString("") { it.content }, "full highlight must round-trip for $language")
        val lines = highlighter.highlightLines(code, language)
        assertEquals(
            code,
            lines.tokensByLine.joinToString("\n") { row -> row.joinToString("") { it.content } },
            "line highlight must round-trip for $language",
        )
    }

    @Test
    fun `javascript highlights multi-char and empty single-quoted strings cleanly`() {
        val code = """const a = 'hello'; const b = ''; const c = 'it\'s ok';"""
        assertRoundTrip("javascript", code)

        val stringTokens = highlighter.highlight(code, "javascript")
            .filterIsInstance<HighlightToken.Styled>()
            .filter { it.type == "string" }
            .map { it.content }
        assertEquals(listOf("'hello'", "''", """'it\'s ok'"""), stringTokens)
    }

    @Test
    fun `javascript template literal preserves escaped backticks without breaking string or interpolation`() {
        val escapedOnly = """const s = `a \`b\` c`;"""
        assertRoundTrip("javascript", escapedOnly)
        val tokens = highlighter.highlight(escapedOnly, "javascript")
        val afterEquals = tokens.dropWhile { !it.content.contains("=") }.drop(1).filterNot { it.content.isBlank() || it.content == ";" }
        assertTrue(afterEquals.all { it is HighlightToken.Styled && it.type == "string" }, "entire template must stay string: $afterEquals")
        assertEquals("""`a \`b\` c`""", afterEquals.joinToString("") { it.content })

        val withInterpolation = """const t = `a \`${'$'}{x}\` c`;"""
        assertRoundTrip("javascript", withInterpolation)
        val interpTokens = highlighter.highlight(withInterpolation, "javascript")
        assertTrue(interpTokens.any { it is HighlightToken.Styled && it.type == "subst" && it.content == "\${x}" })
        val templateSpan = interpTokens.dropWhile { !it.content.contains("=") }.drop(1).filterNot { it.content.isBlank() || it.content == ";" }
        assertTrue(templateSpan.all { it is HighlightToken.Styled && (it.type == "string" || it.type == "subst") })
    }

    @Test
    fun `rust raw string backreference does not truncate on inner quotes or fewer hashes`() {
        val code = """let s = r##"a"b"#c"##; let t = r#"x"y"#; let u = r"plain";"""
        assertRoundTrip("rust", code)

        val fullStrings = highlighter.highlight(code, "rust")
            .filterIsInstance<HighlightToken.Styled>()
            .filter { it.type == "string" }
            .map { it.content }
        assertEquals(
            listOf("""r##"a"b"#c"##""", """r#"x"y"#""", """r"plain""""),
            fullStrings,
        )

        // 增量行状态机也必须同样完整包裹 r##"a"b"#c"##，绝不在内嵌引号或单井号处截断
        val lineResult = highlighter.highlightLines("""let s = r##"a"b"#c"##;""", "rust")
        val lineStrings = lineResult.tokensByLine.single()
            .filterIsInstance<HighlightToken.Styled>()
            .filter { it.type == "string" }
            .joinToString("") { it.content }
        assertEquals("""r##"a"b"#c"##""", lineStrings)
    }
}
