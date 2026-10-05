package com.mine.minechat.core.highlight

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 语法分词 golden：五个内建语法的 scope 归属基线（MR 侧只有 AS 模板空壳，零基线，此处补齐）。
 *
 * 预期值是**人工核对过**的 highlight.js 语义（关键字/字符串/数字/注释/类型/属性各归其位），
 * 不是把实现输出原样抄一遍——所以它同时是正确性证据与回归网。
 *
 * ⚠ 维护：改动 `Samples.kt` 的样例句、或搬入新版内核后，先跑一次取证打印（见 NOTICE.md
 * 「回归门」一节的 dump 片段）人工复核新输出，再更新这里的预期；**不要**看着失败信息照抄。
 */
class LanguageGoldenTest {

    private val highlighter = CodeHighlighter()

    // ---- 断言工具 -------------------------------------------------------------------------------

    /** token 的 scope；未着色文本记为 `plain`。 */
    private fun scopeOf(token: HighlightToken): String =
        if (token is HighlightToken.Styled) token.type else "plain"

    /** 所有「去掉首尾空白后等于 [text]」的 token 的 scope，按出现顺序（避开缩进/换行带来的脆弱性）。 */
    private fun scopesOf(language: String, text: String): List<String> =
        highlighter.highlight(Samples.ALL.first { it.first == language }.second, language)
            .filter { it.content.trim() == text }
            .map(::scopeOf)

    /** 断言 [text] 唯一出现且 scope 为 [expected]。 */
    private fun assertScope(language: String, text: String, expected: String) {
        assertEquals(listOf(expected), scopesOf(language, text), "「$text」在 $language 下的 scope")
    }

    /** 断言分词结果能逐字节拼回原文——一条廉价但极强的不变式，绝大多数分词 bug 都逃不过。 */
    private fun assertRoundTrip(language: String, code: String) {
        assertEquals(
            code,
            highlighter.highlight(code, language).joinToString(separator = "") { it.content },
            "$language 分词必须拼回原文",
        )
    }

    // ---- 各语言 ---------------------------------------------------------------------------------

    @Test
    fun `python 关键字字符串注释数字各归其位`() {
        val code = Samples.PYTHON
        assertRoundTrip("python", code)
        assertEquals(28, highlighter.highlight(code, "python").size, "python token 数（结构基线）")

        assertScope("python", "import", "keyword")
        assertScope("python", "def", "keyword")
        assertScope("python", "if", "keyword")
        assertScope("python", "greet", "title.function")
        // 形参表整体包在 params 里，类型标注 str 是内建。
        assertScope("python", "name:", "params")
        assertEquals(listOf("built_in", "built_in"), scopesOf("python", "str"))
        assertEquals(listOf("keyword", "keyword"), scopesOf("python", "return"))
        // f-string 的插值切出 subst 段，两侧仍是 string。
        assertScope("python", "f\"Hello,", "string")
        assertScope("python", "{name}", "subst")
        assertScope("python", "0", "number")
        assertScope("python", "# greet", "comment")
        assertScope("python", "None", "literal")
    }

    @Test
    fun `xml 标签名属性实体注释各归其位`() {
        val code = Samples.XML
        assertRoundTrip("xml", code)
        assertEquals(15, highlighter.highlight(code, "xml").size, "xml token 数（结构基线）")

        assertScope("xml", "<", "tag")
        assertEquals(listOf("name", "name"), scopesOf("xml", "div"), "开闭标签名都归 name")
        assertScope("xml", "class", "attr")
        assertScope("xml", "\"box\"", "string")
        assertScope("xml", "&amp;", "symbol")
        assertScope("xml", "<!-- note -->", "comment")
    }

    @Test
    fun `json 键值字面量各归其位`() {
        val code = Samples.JSON
        assertRoundTrip("json", code)
        assertEquals(18, highlighter.highlight(code, "json").size, "json token 数（结构基线）")

        // 键（后面跟冒号的字符串）归 attr，普通字符串值归 string。
        assertScope("json", "\"name\"", "attr")
        assertScope("json", "\"mine\"", "string")
        assertScope("json", "{", "punctuation")
        assertScope("json", "42", "number")
        assertScope("json", "true", "keyword")
    }

    @Test
    fun `kotlin 类名函数名与字符串模板各归其位`() {
        val code = Samples.KOTLIN
        assertRoundTrip("kotlin", code)
        assertEquals(15, highlighter.highlight(code, "kotlin").size, "kotlin token 数（结构基线）")

        assertScope("kotlin", "class", "keyword")
        assertScope("kotlin", "Greeter", "title.class")
        assertScope("kotlin", "val", "keyword")
        assertScope("kotlin", "fun", "keyword")
        assertScope("kotlin", "greet", "title")
        assertScope("kotlin", "()", "params")
        assertScope("kotlin", "\"Hi,", "string")
        assertScope("kotlin", "${'$'}name", "variable")
    }

    @Test
    fun `javascript 箭头函数模板串属性访问各归其位`() {
        val code = Samples.JAVASCRIPT
        assertRoundTrip("javascript", code)
        assertEquals(18, highlighter.highlight(code, "javascript").size, "javascript token 数（结构基线）")

        assertEquals(listOf("keyword", "keyword"), scopesOf("javascript", "const"))
        assertScope("javascript", "greet", "title.function")
        assertScope("javascript", "name", "params")
        assertScope("javascript", "return", "keyword")
        assertScope("javascript", "`Hi,", "string")
        assertScope("javascript", "${'$'}{name}", "subst")
        assertScope("javascript", "length", "property")
        assertScope("javascript", "0", "number")
    }

    // ---- 跨语言：注册表范围内都要能拼回原文 --------------------------------------------------------

    @Test
    fun `全部内建语法对样例句都能拼回原文`() {
        Samples.ALL.forEach { (language, code) -> assertRoundTrip(language, code) }
    }
}