package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 解析降级路径 —— 错误用例意图参照官方 `MacroParser.e2e.js` Error Cases。
 * 注意：e2e Error Cases 走 `MacroParser.test()`（macro 规则单入口，:884）—— 该入口未移植
 * （MacroParser.kt KDoc 禁冗余）；本类测 `parseDocument`（document 规则入口），其 MacroStart
 * 多一条第 4 分支「裸 Start 作 plaintext」（chevrotain OR lookahead，maxLookahead=4），
 * 容错路由与 test() 不同，可观测行为以 engine golden「Bracket handling」套件为准
 * （`Test {{§§ hehe` / `Test {{&& hehe {{user}}` 零警告实证）。
 * chevrotain 异常形态/recovery 细节不逐字节复刻（方案 §7：对齐「输出+warning+降级 AST+永不抛」），
 * 可观测降级由阶段 3-5 引擎 golden 验证（不完整宏 → 展平纯文本、嵌套完整宏仍求值）。
 */
class MacroParserErrorTest {

    private fun parse(input: String): MacroParseResult = MacroParser.parseDocument(input)

    private fun singleCall(result: MacroParseResult): MacroCall =
        (result.document!!.items.single() as MacroItemCall).call

    @Test
    fun emptyInputYieldsNullDocument() {
        // ST：parseDocument('') → { cst:null, errors:[{message:'Input is empty'}] }（不经词法）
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
        // {{}}：活体 ST parseDocument（document 规则入口）取证 —— lexingErrors 0 / parserErrors 1，
        // Macro.Start 走第 4 分支 CONSUME(...,LABEL:'plaintext') 作纯文本，尾部 Macro.End 触发文档级
        // resync 记 1 错（ST 消息 "Redundant input, expecting EOF but found: }}"；本移植对齐观测量 =
        // 1 错 + 输出保 "{{}}"，recovery 消息不逐字节 —— 方案 §7）。
        // 注：e2e Error Cases 用 MacroParser.test()（macro 规则单入口，:884）断言缺标识符 NoViableAlt，
        //     那是**不同入口**；test() 未移植（MacroParser.kt KDoc 禁冗余），本类只测 parseDocument。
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
        // {{user：e2e 原文错误 message 逐字节一致（EOF found ''）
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
        // {{：活体 ST parseDocument 取证 —— lexingErrors 0 / parserErrors 0，CST plaintext:[Macro.Start]。
        // 窗口仅 [Start]，chevrotain 第 4 分支 CONSUME(Macro.Start, LABEL:'plaintext') 单 token 路径命中，
        // 无 Macro.End 可失配（EOF）→ 零错误。macroPathAhead() 前瞻见 EOF → false → 走裸 Start 分支。
        val result = parse("{{")
        assertEquals(emptyList(), result.lexingErrors)
        assertEquals(emptyList(), result.parserErrors)
        val item = result.document!!.items.single() as MacroItemToken
        assertEquals(MacroTokenType.MacroStart, item.token.type)
        assertEquals("{{", item.token.text)
    }

    @Test
    fun invalidIdentifierStartIsPlaintextNoError() {
        // {{§%€blah}}：词法经 ModePopper 无声弹回 plaintext（零词法错误）→ tokens [Macro.Start, Plaintext]。
        // 活体 ST parseDocument 取证 —— parserErrors 0，CST plaintext:[Macro.Start("{{"), Plaintext("§%€blah}}")]：
        // 窗口 [Start, Plaintext] 无 macro 可行路径（Plaintext ∉ FIRST(macroBody|variableExpr)）→
        // chevrotain 第 4 分支裸 Start 作纯文本，与 `Test {{§§ hehe`（golden 零警告）同型。
        // 注：e2e「invalid identifier」NoViableAlt 断言走 test() macro 规则单入口 —— 非本入口语义。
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
        // {{user {{x}}：外层未闭合（EOF）→ endToken null；嵌套完整宏保留在参数项里，
        // 阶段 3 #flattenIncompleteMacro 展平外层 token、嵌套宏仍独立求值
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
        // {{a:}}：argumentAllowingColons 的 AT_LEAST_ONE 违例 → 记错并零参数
        // （ST：arguments 节点仅 separator 无 argument 子节点 → args []，非 ['']）
        val result = parse("{{a:}}")
        assertEquals(1, result.parserErrors.size)
        assertTrue(result.parserErrors.single().message.contains("at least one argument token"))
        val call = singleCall(result)
        assertEquals(emptyList(), call.arguments!!.args)
        assertNotNull(call.endToken)
    }

    @Test
    fun filterSyntaxDegradesTokenwise() {
        // {{a|filter}}：ST 语法无过滤器分支（求值层未实现 —— D4），chevrotain resync 丢弃
        // token 后按原文间隙回填；此处等价降级：宏未闭合 + 余 token 逐个放行记错，输出同为原文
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
