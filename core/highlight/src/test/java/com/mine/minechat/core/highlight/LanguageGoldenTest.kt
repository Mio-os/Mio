package com.mine.minechat.core.highlight

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 语法分词 golden：五个内建语法的 scope 归属基线。
 *
 * 预期值是**人工核对过的**语义（关键字/字符串/数字/注释/类型/属性各归其位），不是把实现输出
 * 原样抄一遍——所以它同时是正确性证据与回归网。token 数是结构基线：改规则顺序 / 增删规则
 * 都会动它，须连同 scope 断言一起复核。
 *
 * ⚠ 维护：改动 `Samples.kt` 的样例句、或调整任一语言文件的规则后，先临时打印实际分词
 * 逐条人工复核，再更新这里的预期；**不要**看着失败信息照抄。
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
        assertEquals(31, highlighter.highlight(code, "python").size, "python token 数（结构基线）")

        assertScope("python", "import", "keyword")
        assertScope("python", "def", "keyword")
        assertScope("python", "if", "keyword")
        assertEquals(listOf("keyword", "keyword"), scopesOf("python", "return"))
        assertScope("python", "greet", "title.function")
        assertEquals(listOf("built_in", "built_in"), scopesOf("python", "str"))
        assertScope("python", "len", "built_in")
        // f-string：前缀+引号发 string，插值段 {name} 切出 subst，其余内文保持 string 色。
        assertScope("python", "f\"", "string")
        assertScope("python", "Hello,", "string")
        assertScope("python", "{name}", "subst")
        assertScope("python", "!", "string")
        assertScope("python", "0", "number")
        assertScope("python", "# greet", "comment")
        assertScope("python", "None", "literal")
        assertScope("python", "->", "operator")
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
        assertEquals(19, highlighter.highlight(code, "kotlin").size, "kotlin token 数（结构基线）")

        assertScope("kotlin", "class", "keyword")
        assertScope("kotlin", "Greeter", "title.class")
        assertScope("kotlin", "val", "keyword")
        assertScope("kotlin", "fun", "keyword")
        assertScope("kotlin", "greet", "title.function")
        assertEquals(listOf("type", "type"), scopesOf("kotlin", "String"))
        // 字符串模板：$name 切出 variable，其余内文保持 string 色。
        assertScope("kotlin", "Hi,", "string")
        assertScope("kotlin", "\$name", "variable")
    }

    @Test
    fun `javascript 箭头函数模板串属性访问各归其位`() {
        val code = Samples.JAVASCRIPT
        assertRoundTrip("javascript", code)
        assertEquals(20, highlighter.highlight(code, "javascript").size, "javascript token 数（结构基线）")

        assertEquals(listOf("keyword", "keyword"), scopesOf("javascript", "const"))
        assertScope("javascript", "greet", "title.function")
        assertScope("javascript", "return", "keyword")
        // 模板串：反引号与内文发 string，插值段 ${…} 切出 subst。
        assertEquals(listOf("string", "string"), scopesOf("javascript", "`"))
        assertScope("javascript", "Hi,", "string")
        assertScope("javascript", "\${name}", "subst")
        assertScope("javascript", "length", "property")
        assertScope("javascript", "0", "number")
        assertScope("javascript", "=>", "operator")
    }

    // ---- 跨语言：注册表范围内都要能拼回原文 --------------------------------------------------------

    @Test
    fun `全部内建语法对样例句都能拼回原文`() {
        Samples.ALL.forEach { (language, code) -> assertRoundTrip(language, code) }
    }
}
