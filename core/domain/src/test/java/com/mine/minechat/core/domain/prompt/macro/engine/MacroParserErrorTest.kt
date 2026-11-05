package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 解析降级路径单测：验证空输入、未闭合宏、非法标识符等错误输入下
// 「输出 + 警告 + 降级 AST + 永不抛」的可观测行为。
class MacroParserErrorTest {

    private fun parse(input: String): MacroParseResult = MacroParser.parseDocument(input)

    private fun singleCall(result: MacroParseResult): MacroCall =
        (result.document!!.items.single() as MacroItemCall).call

    @Test
    fun emptyInputYieldsNullDocument() {
        val result = parse("")
        assertNull(result.document)
        assertEquals(emptyList(), result.lexingErrors)
        assertEquals(1, result.parserErrors.size)
        assertEquals("Input is empty", result.parserErrors.single().message)
        assertEquals(0, result.parserErrors.single().offset)
        assertTrue(result.hasErrors)
    }

    @Test
    fun emptyMacroStartIsPlaintextPlusRedundantEnd() {
        // {{}}：Start 作纯文本，尾部 End 触发文档级 resync 记 1 错，输出保原文
        val result = parse("{{}}")
        assertEquals(emptyList(), result.lexingErrors)
        assertEquals(1, result.parserErrors.size)
        val message = result.parserErrors.single().message
        assertTrue(message.contains("'}}'"), message)
        val items = result.document!!.items
        assertEquals(2, items.size)
        val start = (items[0] as MacroItemToken).token
        assertEquals(MacroTokenType.MacroStart, start.type)
        assertEquals("{{", start.text)
        assertEquals(MacroTokenType.MacroEnd, (items[1] as MacroItemToken).token.type)
    }

    @Test
    fun incompleteMacroAtEofSynthesizesEnd() {
        val result = parse("{{user")
        assertEquals(1, result.parserErrors.size)
        val error = result.parserErrors.single()
        assertEquals("Expecting token of type --> Macro.End <-- but found --> '' <--", error.message)
        assertEquals(6, error.offset)
        val call = singleCall(result)
        assertNull(call.endToken) // 等价 ST isInsertedInRecovery → 阶段 3 展平
        assertEquals("user", call.name)
        assertEquals(5, call.lastTokenEndOffset)
        assertEquals(5, result.document!!.items.single().endOffset)
    }

    @Test
    fun bareStartAtEofIsPlaintextNoError() {
        // {{：窗口仅 [Start]，走裸 Start 纯文本路径，EOF 无 End 可失配 → 零错误
        val result = parse("{{")
        assertEquals(emptyList(), result.lexingErrors)
        assertEquals(emptyList(), result.parserErrors)
        val item = result.document!!.items.single() as MacroItemToken
        assertEquals(MacroTokenType.MacroStart, item.token.type)
        assertEquals("{{", item.token.text)
    }

    @Test
    fun invalidIdentifierStartIsPlaintextNoError() {
        // {{§%€blah}}：词法无声弹回 plaintext，窗口无可行 macro 路径 → 裸 Start 作纯文本，零错误
        val result = parse("{{§%€blah}}")
        assertEquals(emptyList(), result.lexingErrors)
        assertEquals(emptyList(), result.parserErrors)
        val items = result.document!!.items
        assertEquals(2, items.size)
        val start = (items[0] as MacroItemToken).token
        assertEquals(MacroTokenType.MacroStart, start.type)
        assertEquals("{{", start.text)
        val rest = (items[1] as MacroItemToken).token
        assertEquals(MacroTokenType.Plaintext, rest.type)
        assertEquals("§%€blah}}", rest.text)
    }

    @Test
    fun incompleteOuterKeepsNestedMacro() {
        // {{user {{x}}：外层未闭合展平，嵌套完整宏仍独立求值
        val result = parse("{{user {{x}}")
        assertEquals(1, result.parserErrors.size)
        val call = singleCall(result)
        assertEquals("user", call.name)
        assertNull(call.endToken)
        val nested = (call.arguments!!.args.single().items.single() as MacroItemCall).call
        assertEquals("x", nested.name)
        assertNotNull(nested.endToken)
        assertEquals(11, call.lastTokenEndOffset)
    }

    @Test
    fun variableWithoutNameDegrades() {
        // {{.}}：Var.Identifier 缺失（e2e 意图），scope 保留、名称 ''、End 真实
        val result = parse("{{.}}")
        assertEquals(1, result.parserErrors.size)
        val message = result.parserErrors.single().message
        assertTrue(message.contains("Var.Identifier"), message)
        assertTrue(message.contains("'}}'"), message)
        val call = singleCall(result)
        val variable = call.variable!!
        assertNull(variable.nameToken)
        assertEquals("", variable.name)
        assertNull(variable.operator)
        assertNotNull(call.endToken)
    }

    @Test
    fun incompleteVariableValueKeepsNested() {
        // {{.x = {{user}}：外层 EOF 未闭合；变量值内嵌套宏完整
        val result = parse("{{.x = {{user}}")
        assertEquals(1, result.parserErrors.size)
        val call = singleCall(result)
        assertNull(call.endToken)
        val value = call.variable!!.operator!!.value!!
        val nested = (value.items.single() as MacroItemCall).call
        assertEquals("user", nested.name)
        assertNotNull(nested.endToken)
    }

    @Test
    fun singleColonWithoutArgumentErrors() {
        // {{a:}}：AT_LEAST_ONE 违例 → 记错并零参数（args []，非 ['']）
        val result = parse("{{a:}}")
        assertEquals(1, result.parserErrors.size)
        assertTrue(result.parserErrors.single().message.contains("at least one argument token"))
        val call = singleCall(result)
        assertEquals(emptyList(), call.arguments!!.args)
        assertNotNull(call.endToken)
    }

    @Test
    fun filterSyntaxDegradesTokenwise() {
        // {{a|filter}}：ST 无过滤器语法，resync 丢弃 token 后逐个放行记错，输出同为原文
        val result = parse("{{a|filter}}")
        assertEquals(4, result.parserErrors.size)
        val items = result.document!!.items
        assertEquals(4, items.size)
        val call = (items[0] as MacroItemCall).call
        assertEquals("a", call.name)
        assertNull(call.endToken)
        assertEquals(
            listOf("|", "filter", "}}"),
            items.drop(1).map { (it as MacroItemToken).token.text },
        )
    }
}
