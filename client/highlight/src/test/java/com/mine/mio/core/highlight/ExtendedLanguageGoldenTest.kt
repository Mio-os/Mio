package com.mine.mio.core.highlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 扩展语言分词回归：覆盖新增 10 门语言与 HTML <style> 子语言的语义 scope 与拼回不变式。
class ExtendedLanguageGoldenTest {

    private val highlighter = CodeHighlighter()

    private fun scopeOf(token: HighlightToken): String =
        if (token is HighlightToken.Styled) token.type else "plain"

    private fun scopesOf(language: String, code: String, text: String): List<String> =
        highlighter.highlight(code, language)
            .filter { it.content.trim() == text }
            .map(::scopeOf)

    private fun assertRoundTrip(language: String, code: String) {
        assertEquals(code, highlighter.highlight(code, language).joinToString("") { it.content })
    }

    @Test
    fun `markdown 标题引用粗斜体代码链接与围栏各归其位`() {
        val code = Samples.MARKDOWN
        assertRoundTrip("md", code)
        assertEquals(listOf("section"), scopesOf("md", code, "# Title"))
        assertEquals(listOf("quote"), scopesOf("md", code, "> quote line"))
        assertEquals(listOf("bullet"), scopesOf("md", code, "-"))
        assertEquals(listOf("strong"), scopesOf("md", code, "**bold**"))
        assertEquals(listOf("emphasis"), scopesOf("md", code, "*italic*"))
        assertEquals(listOf("string"), scopesOf("md", code, "`code`"))
        assertEquals(listOf("link"), scopesOf("md", code, "https://example.com"))
    }

    @Test
    fun `bash 注释双引号变量与关键字各归其位`() {
        val code = Samples.BASH
        assertRoundTrip("bash", code)
        assertEquals(listOf("meta"), scopesOf("bash", code, "#!/usr/bin/env bash"))
        assertEquals(listOf("comment"), scopesOf("bash", code, "# comment"))
        assertEquals(listOf("attr"), scopesOf("bash", code, "NAME"))
        assertEquals(listOf("keyword"), scopesOf("bash", code, "if"))
        assertEquals(listOf("built_in"), scopesOf("bash", code, "echo"))
        assertEquals(listOf("variable"), scopesOf("bash", code, "\${NAME}"))
    }

    @Test
    fun `typescript 接口原始类型与模板插值各归其位`() {
        val code = Samples.TYPESCRIPT
        assertRoundTrip("ts", code)
        assertEquals(listOf("keyword"), scopesOf("ts", code, "interface"))
        assertEquals(listOf("title.class", "type"), scopesOf("ts", code, "User"))
        assertEquals(listOf("keyword"), scopesOf("ts", code, "readonly"))
        assertEquals(listOf("type", "type"), scopesOf("ts", code, "number"))
        assertEquals(listOf("type"), scopesOf("ts", code, "string"))
        assertEquals(listOf("subst"), scopesOf("ts", code, "\${id}"))
    }

    @Test
    fun `java 与 cpp 注解预处理类型函数名各归其位`() {
        assertRoundTrip("java", Samples.JAVA)
        assertEquals(listOf("meta"), scopesOf("java", Samples.JAVA, "@Deprecated"))
        assertEquals(listOf("title.class"), scopesOf("java", Samples.JAVA, "Greeter"))
        assertEquals(listOf("title.function"), scopesOf("java", Samples.JAVA, "greet"))

        assertRoundTrip("cpp", Samples.CPP)
        assertEquals(listOf("meta"), scopesOf("cpp", Samples.CPP, "#include <vector>"))
        assertEquals(listOf("title.class"), scopesOf("cpp", Samples.CPP, "Point"))
        assertEquals(listOf("title.function"), scopesOf("cpp", Samples.CPP, "sum"))
        assertEquals(listOf("comment"), scopesOf("cpp", Samples.CPP, "// ok"))
    }

    @Test
    fun `go 与 rust 关键字宏生命周期与内建函数各归其位`() {
        assertRoundTrip("go", Samples.GO)
        assertEquals(listOf("keyword"), scopesOf("go", Samples.GO, "package"))
        assertEquals(listOf("title.class"), scopesOf("go", Samples.GO, "User"))
        assertEquals(listOf("built_in"), scopesOf("go", Samples.GO, "len"))
        assertEquals(listOf("operator"), scopesOf("go", Samples.GO, ":="))

        assertRoundTrip("rust", Samples.RUST)
        assertEquals(listOf("meta"), scopesOf("rust", Samples.RUST, "#[derive(Debug)]"))
        assertEquals(listOf("symbol", "symbol"), scopesOf("rust", Samples.RUST, "'a"))
        assertEquals(listOf("built_in"), scopesOf("rust", Samples.RUST, "println!"))
        assertEquals(listOf("number"), scopesOf("rust", Samples.RUST, "42u32"))
    }

    @Test
    fun `sql yaml css 与 html style 子语言各归其位`() {
        assertRoundTrip("sql", Samples.SQL)
        assertEquals(listOf("comment"), scopesOf("sql", Samples.SQL, "-- query"))
        assertEquals(listOf("keyword"), scopesOf("sql", Samples.SQL, "SELECT"))
        assertEquals(listOf("built_in"), scopesOf("sql", Samples.SQL, "COUNT"))
        assertEquals(listOf("attr"), scopesOf("sql", Samples.SQL, "`users`"))
        assertEquals(listOf("string"), scopesOf("sql", Samples.SQL, "'Mio'"))

        assertRoundTrip("yaml", Samples.YAML)
        assertEquals(listOf("meta"), scopesOf("yaml", Samples.YAML, "---"))
        assertEquals(listOf("comment"), scopesOf("yaml", Samples.YAML, "# config"))
        assertEquals(listOf("attr"), scopesOf("yaml", Samples.YAML, "name"))
        assertEquals(listOf("literal"), scopesOf("yaml", Samples.YAML, "true"))
        assertEquals(listOf("bullet"), scopesOf("yaml", Samples.YAML, "-"))
        assertEquals(listOf("number"), scopesOf("yaml", Samples.YAML, "8080"))

        assertRoundTrip("css", Samples.CSS)
        assertEquals(listOf("keyword"), scopesOf("css", Samples.CSS, "@media"))
        assertEquals(listOf("selector-class"), scopesOf("css", Samples.CSS, ".card"))
        assertEquals(listOf("selector-pseudo"), scopesOf("css", Samples.CSS, ":hover"))
        assertEquals(listOf("attribute"), scopesOf("css", Samples.CSS, "color"))
        assertEquals(listOf("number"), scopesOf("css", Samples.CSS, "#ff00aa"))
        assertEquals(listOf("meta"), scopesOf("css", Samples.CSS, "!important"))

        val html = "<style>.box { color: #fff; }</style>"
        assertRoundTrip("html", html)
        assertTrue(scopesOf("html", html, ".box").contains("selector-class"))
        assertTrue(scopesOf("html", html, "#fff").contains("number"))
    }
}
