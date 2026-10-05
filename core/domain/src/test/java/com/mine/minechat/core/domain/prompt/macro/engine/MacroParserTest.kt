package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 阶段 2 验收（方案 §6）：自写单测 —— 用例意图参照官方 `MacroParser.e2e.js`
 * （其 50 例 CST 投影不收，断言改为 typed AST 形状 + 偏移契约），覆盖：文档结构、
 * `::`/`:`/空白分隔参数、注释宏、标志、任意深度嵌套宏、变量简写（15 运算符）、空参数。
 * 降级路径（未闭合/缺标识符/过滤器 token/空输入）见 [MacroParserErrorTest]。
 */
class MacroParserTest {

    private fun parse(input: String): MacroParseResult = MacroParser.parseDocument(input)

    /** 干净解析：零词法/解析错误，文档单宏条目且覆盖整个输入。 */
    private fun cleanCall(input: String): MacroCall {
        val result = parse(input)
        assertEquals(emptyList(), result.lexingErrors.map { it.message }, "词法错误 [$input]")
        assertEquals(emptyList(), result.parserErrors.map { it.message }, "解析错误 [$input]")
        val call = (result.document!!.items.single() as MacroItemCall).call
        assertEquals(0, call.startOffset, "起始偏移 [$input]")
        assertEquals(input.length - 1, call.endOffset, "结束偏移 [$input]")
        return call
    }

    /** Walker rawArgText 等价物：按参数 location 切原文（空参数 → ''）。 */
    private fun argTexts(input: String): List<String> = cleanCall(input).arguments!!.args.map { arg ->
        arg.location?.let { input.substring(it.first, it.last + 1) } ?: ""
    }

    private fun argLocations(input: String): List<IntRange?> = cleanCall(input).arguments!!.args.map { it.location }

    private fun flagTexts(input: String): List<String> = cleanCall(input).flags.map { it.text }

    @Test
    fun parsesSimpleMacro() {
        val call = cleanCall("{{user}}")
        assertEquals("user", call.name)
        assertEquals(MacroTokenType.MacroIdentifier, call.identifier!!.type)
        assertEquals("{{", call.startToken.text)
        assertEquals("}}", call.endToken!!.text)
        assertEquals(emptyList(), call.flags)
        assertNull(call.arguments)
        assertNull(call.variable)

        // {{  user  }}：空白是词法 SKIPPED，identifier 偏移贴合实文
        val spaced = cleanCall("{{  user  }}")
        assertEquals("user", spaced.name)
        val spacedIdent = spaced.identifier!!
        assertEquals(4..7, spacedIdent.startOffset..spacedIdent.endOffset)
    }

    @Test
    fun parsesDocumentMixedContent() {
        val result = parse("hello {{user}} world")
        assertFalse(result.hasErrors)
        val items = result.document!!.items
        assertEquals(3, items.size)
        assertEquals("hello ", (items[0] as MacroItemToken).token.text)
        assertEquals("user", (items[1] as MacroItemCall).call.name)
        assertEquals(6..13, items[1].startOffset..items[1].endOffset)
        assertEquals(" world", (items[2] as MacroItemToken).token.text)

        // {{{user}}}：首 `{` 为独立 Plaintext.OpenBrace 条目
        val braced = parse("{{{user}}}").document!!.items
        assertEquals(3, braced.size)
        assertEquals(MacroTokenType.PlaintextOpenBrace, (braced[0] as MacroItemToken).token.type)
        assertEquals("user", (braced[1] as MacroItemCall).call.name)
        assertEquals("}", (braced[2] as MacroItemToken).token.text)

        // 宏不在开头于文档级正常（e2e 的 prefix 报错仅针对 macro 规则单入口 test()，不移植）
        val prefixed = parse("something{{user}}")
        assertFalse(prefixed.hasErrors)
        val prefixedItems = prefixed.document!!.items
        assertEquals(2, prefixedItems.size)
        assertEquals("something", (prefixedItems[0] as MacroItemToken).token.text)
    }

    @Test
    fun parsesDoubleColonArguments() {
        assertEquals(listOf("myvar"), argTexts("{{getvar::myvar}}"))
        assertEquals(listOf(10..14), argLocations("{{getvar::myvar}}"))
        assertEquals(listOf("myvar", "value"), argTexts("{{setvar::myvar::value}}"))
        // 空参数：MANY 零迭代 → items 空 → location null → rawArgText ''
        assertEquals(listOf(""), argTexts("{{something::}}"))
        assertNull(cleanCall("{{something::}}").arguments!!.args.single().location)
        assertEquals(listOf("myvar", ""), argTexts("{{setvar::myvar::}}"))
        // 单冒号在 `::` 分隔下属于参数内容
        assertEquals(listOf("with:single:colons"), argTexts("{{something::with:single:colons}}"))
        // 参数前后空白是词法 SKIPPED，location 贴合实文（`{{`+`something`+`::`+2 空格 → spaced 起于 15）
        assertEquals(listOf("spaced"), argTexts("{{something::  spaced  }}"))
        assertEquals(listOf(15..20), argLocations("{{something::  spaced  }}"))
    }

    @Test
    fun parsesLegacyArguments() {
        assertEquals(listOf("3d20"), argTexts("{{roll:3d20}}"))
        assertEquals(listOf("1d5"), argTexts("{{roll 1d5}}"))
        assertEquals(listOf("20"), argTexts("{{roll 20}}"))
        assertEquals(listOf("something:else"), argTexts("{{legacy:something:else}}"))
        // `:` 后的单参数允许内含 `::`（argumentAllowingColons）
        assertEquals(listOf("this contains::double::colons"), argTexts("{{reverse:this contains::double::colons}}"))
        assertEquals(listOf("\"abannedword\""), argTexts("{{banned \"abannedword\"}}"))
        assertEquals(listOf("\"\""), argTexts("{{banned \"\"}}"))
        assertEquals(listOf("HH:mm"), argTexts("{{datetimeformat HH:mm}}"))
        assertEquals(listOf("me"), argTexts("{{user me}}"))
        // 引号参数 = Quote+Identifier+Quote 三项，location 含引号
        val quoted = cleanCall("{{banned \"abannedword\"}}").arguments!!.args.single()
        assertEquals(
            listOf(MacroTokenType.ArgsQuote, MacroTokenType.Identifier, MacroTokenType.ArgsQuote),
            quoted.items.map { (it as MacroItemToken).token.type },
        )
        assertEquals(9..21, quoted.location)
    }

    @Test
    fun parsesCommentMacros() {
        val call = cleanCall("{{//comment}}")
        assertEquals("//", call.name)
        assertEquals(MacroTokenType.MacroDoubleSlash, call.identifier!!.type)
        assertEquals(listOf("comment"), argTexts("{{//comment}}"))
        assertEquals(listOf("comment"), argTexts("{{// comment}}"))
        assertEquals(listOf("!@#\$%^&*()_+"), argTexts("{{//!@#\$%^&*()_+}}"))
        assertEquals(listOf("!@flags"), argTexts("{{//!@flags}}"))
        // 多行注释：location 跨越被 SKIPPED 的换行/空白，切片保留原文
        val multiline = "{{// This is a multiline comment.\nThis is the second line\n}}"
        assertEquals(listOf("This is a multiline comment.\nThis is the second line"), argTexts(multiline))
    }

    @Test
    fun parsesFlags() {
        assertEquals(listOf("!"), flagTexts("{{!user}}"))
        assertEquals(listOf("!", "?"), flagTexts("{{!?user}}"))
        assertEquals(listOf("!", ">"), flagTexts("{{ ! > macro }}"))
        assertEquals("macro", cleanCall("{{ ! > macro }}").name)
        assertEquals(listOf("#"), flagTexts("{{#legacy}}"))
        assertEquals(listOf("/"), flagTexts("{{/closing}}"))
        assertEquals(MacroTokenType.MacroFilterFlag, cleanCall("{{>filtered}}").flags.single().type)
        assertEquals(listOf("!", "?", "~", ">", "#", "/"), flagTexts("{{!?~>#/x}}"))
        // 标志与参数并存
        assertEquals(listOf("!"), flagTexts("{{!setvar::value::test}}"))
        assertEquals(listOf("value", "test"), argTexts("{{!setvar::value::test}}"))
    }

    @Test
    fun parsesNestedMacros() {
        val input = "{{outer::word {{inner}}}}"
        val arg = cleanCall(input).arguments!!.args.single()
        assertEquals(2, arg.items.size)
        assertEquals("word", (arg.items[0] as MacroItemToken).token.text)
        val inner = (arg.items[1] as MacroItemCall).call
        assertEquals("inner", inner.name)
        assertNotNull(inner.endToken)
        assertEquals(9..22, arg.location)
        assertEquals("word {{inner}}", input.substring(arg.location!!.first, arg.location!!.last + 1))

        // 相邻两个嵌套宏
        val two = cleanCall("{{outer::word {{i1}}{{i2}}}}").arguments!!.args.single()
        assertEquals(3, two.items.size)
        assertEquals(listOf("i1", "i2"), two.items.drop(1).map { (it as MacroItemCall).call.name })

        // 任意深度：{{a::{{b::{{c}}}}}}
        val deep = "{{a::{{b::{{c}}}}}}"
        val b = (cleanCall(deep).arguments!!.args.single().items.single() as MacroItemCall).call
        assertEquals("b", b.name)
        val c = (b.arguments!!.args.single().items.single() as MacroItemCall).call
        assertEquals("c", c.name)
        assertNotNull(c.endToken)
    }

    @Test
    fun parsesVariableShorthand() {
        val local = cleanCall("{{.myvar}}")
        assertNull(local.identifier)
        val variable = local.variable!!
        assertEquals(".", variable.scopeToken.text)
        assertFalse(variable.isGlobal)
        assertEquals("myvar", variable.name)
        assertNull(variable.operator)

        assertTrue(cleanCall("{{\$myvar}}").variable!!.isGlobal)
        assertEquals("my-var", cleanCall("{{.my-var}}").variable!!.name)
    }

    @Test
    fun parsesVariableOperators() {
        val set = cleanCall("{{.myvar = hello}}").variable!!.operator!!
        assertEquals(MacroTokenType.VarEquals, set.operatorToken.type)
        assertEquals(listOf("hello"), set.value!!.items.map { (it as MacroItemToken).token.text })

        val inc = cleanCall("{{.counter++}}").variable!!.operator!!
        assertEquals("++", inc.operatorToken.text)
        assertNull(inc.value)
        assertEquals("--", cleanCall("{{\$counter--}}").variable!!.operator!!.operatorToken.text)

        val add = cleanCall("{{.myvar += 5}}").variable!!.operator!!
        assertEquals("+=", add.operatorToken.text)
        assertEquals(MacroTokenType.Unknown, (add.value!!.items.single() as MacroItemToken).token.type)

        // 变量值内嵌宏
        val nested = cleanCall("{{.myvar = Hello {{user}}}}").variable!!.operator!!.value!!
        assertEquals(2, nested.items.size)
        assertEquals("Hello", (nested.items[0] as MacroItemToken).token.text)
        assertEquals("user", (nested.items[1] as MacroItemCall).call.name)

        assertEquals(
            listOf("spaced"),
            cleanCall("{{ .myvar = spaced }}").variable!!.operator!!.value!!.items.map { (it as MacroItemToken).token.text },
        )

        // 值可为空：variableValue 节点存在但 items 空（Walker 求值 ''）
        val empty = cleanCall("{{.x =}}").variable!!.operator!!
        assertEquals("=", empty.operatorToken.text)
        assertNotNull(empty.value)
        assertEquals(emptyList(), empty.value.items)
    }
}
