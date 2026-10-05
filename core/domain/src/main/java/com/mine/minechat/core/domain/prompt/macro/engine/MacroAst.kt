package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏语法树（typed AST）—— 方案 §10.2/D3：取代 ST chevrotain CST（50 例 CST 投影 e2e 不移植），
 * 节点形状由 `MacroCstWalker` 的消费契约决定（阶段 3 移植对象）：
 * 参数 rawArgText 按 location 切原文、rawInner 按已求值参数偏移回填、文档按条目偏移拼接。
 *
 * 偏移契约（chevrotain nodeLocationTracking:'full' 等价，与 [MacroToken] 一致）：
 * startOffset/endOffset 为相对被解析输入文本的绝对偏移，endOffset **含**末字符。
 *
 * 降级契约（对齐 ST 错误恢复的「输出 + warning」，异常形态不逐字节对齐 —— 方案 §7）：
 * - [MacroCall.endToken] == null：`}}` 缺失（EOF/失配未消费），等价 ST recovery 插入 token
 *   （isInsertedInRecovery → #isRecoveryToken），阶段 3 Walker 将其 token 展平为纯文本、
 *   嵌套完整宏仍独立求值（#flattenIncompleteMacro）；
 * - [MacroCall.identifier] / [MacroVariableExpr.nameToken] == null：NoViableAlt 降级缺失，
 *   名称取 ''（ST：`identifierTokens[0]?.image || ''`）。
 */

/** 文档/参数/变量值条目：文本 token 或嵌套宏调用（ST 三处消费形状一致，统一建模）。 */
sealed interface MacroItem {
    val startOffset: Int
    val endOffset: Int
}

/** 条目 = 普通 token（文档级 Plaintext/OpenBrace；参数内 Identifier/Unknown/`:`/`=`/`"`/`::`；变量值 Identifier/Unknown）。 */
data class MacroItemToken(val token: MacroToken) : MacroItem {
    override val startOffset: Int get() = token.startOffset
    override val endOffset: Int get() = token.endOffset
}

/** 条目 = 嵌套宏（`{{a::{{b}}}}` 参数内、`{{.x = {{b}}}}` 变量值内、文档级宏）。 */
data class MacroItemCall(val call: MacroCall) : MacroItem {
    override val startOffset: Int get() = call.startOffset
    override val endOffset: Int get() = call.endOffset ?: call.lastTokenEndOffset
}

/** 解析产物文档（ST document 规则；items 按解析序即偏移升序）。 */
data class MacroDocument(val items: List<MacroItem>)

/**
 * 单次宏调用（ST macro 规则节点：Macro.Start + flags + OR(variableExpr | macroBody) + Macro.End）。
 * 不变量：[variable] 非空 ⟹ [identifier]/[arguments] 均为空（语法 OR 互斥）；反之可任意组合
 * （降级路径存在 identifier 缺失但 arguments 已进入的形态，如 `{{ {{x}}`）。
 */
data class MacroCall(
    /** `{{`（Macro.Start）。 */
    val startToken: MacroToken,
    /** `}}`（Macro.End）；null = 未闭合降级（等价 ST recovery 插入，见文件头契约）。 */
    val endToken: MacroToken?,
    /** 标志原始 token（`!?~#/` + 过滤标志 `>`）按出现序（Walker → parseFlags(images)）。 */
    val flags: List<MacroToken>,
    /** Macro.Identifier 或 Macro.DoubleSlash（`//` 注释宏）；null = NoViableAlt 降级缺失。 */
    val identifier: MacroToken?,
    /** arguments 规则产物；null = OPTION 未进入（无参数）。 */
    val arguments: MacroArguments?,
    /** variableExpr 分支（`.x`/`$x` 简写）。 */
    val variable: MacroVariableExpr?,
    /** 最后实际消费 token 的结束偏移（未闭合宏的 endOffset 兜底，对应 ST CST 节点 location 末端）。 */
    val lastTokenEndOffset: Int,
) {
    val startOffset: Int get() = startToken.startOffset

    /** 完整宏的结束偏移（含）；null = 未闭合（ST #getMacroRange 此时 endOffset 为 NaN，Walker 不读取）。 */
    val endOffset: Int? get() = endToken?.endOffset

    /** 具名宏名称（`//` 为注释宏；缺失时 ''，同 ST）。变量宏不走此字段（Walker 先判 [variable]）。 */
    val name: String get() = identifier?.text ?: ""
}

/**
 * arguments = OR[`::` + AT_LEAST_ONE_SEP(argument, SEP=`::`) | OPTION(`:`) + argumentAllowingColons]。
 * 分隔符 token 不入 AST：Walker 只消费 argument 节点列表（rawArgText 由 location 切片），
 * 分隔符仅对 CST 投影测试有意义（不收）。
 */
data class MacroArguments(val args: List<MacroArgument>)

/**
 * 单个参数（argument = MANY(有效 token)，可为空 —— 如 `{{setvar::x::}}` 第二参数：
 * items 空 → location null → Walker rawArgText ''，同 ST `location ? slice : ''`）。
 */
data class MacroArgument(val items: List<MacroItem>) {
    /** ST #getArgumentLocation：子项最小 start / 最大 end（含）；items 空则 null。 */
    val location: IntRange?
        get() = if (items.isEmpty()) null else items.minOf { it.startOffset }..items.maxOf { it.endOffset }
}

/** 变量表达式（variableExpr = scope + Var.Identifier + OPTION2(variableOperator)）。 */
data class MacroVariableExpr(
    /** Var.LocalPrefix(`.`) / Var.GlobalPrefix(`$`)。 */
    val scopeToken: MacroToken,
    /** Var.Identifier；null = 降级缺失（名称 ''）。 */
    val nameToken: MacroToken?,
    val operator: MacroVarOperator?,
) {
    /** ST：isGlobal = 无 LocalPrefix token。 */
    val isGlobal: Boolean get() = scopeToken.type == MacroTokenType.VarGlobalPrefix
    val name: String get() = nameToken?.text ?: ""
}

/**
 * 变量运算符（15 种，Walker 按 image 切换 operation）。
 * [value] 非空 ⟺ 值运算符（13 种；items 可为空 —— `{{.x =}}` → 求值 ''）；`++`/`--` 为 null。
 */
data class MacroVarOperator(
    val operatorToken: MacroToken,
    val value: MacroVarValue?,
)

/** variableValue = MANY2(macro | Identifier | Unknown)，可为空（ST 节点仍存在）。 */
data class MacroVarValue(val items: List<MacroItem>)

/** 解析错误（chevrotain IRecognitionException 对应物；引擎只消费计数与 message → warning）。 */
data class MacroParserError(val message: String, val offset: Int, val line: Int, val column: Int)

/**
 * ST parseDocument 返回（{cst, errors, lexingErrors, parserErrors}）。
 * 差异：ST errors 为词法+解析异构拼接（空输入的 'Input is empty' 只进 errors 不进两子表），
 * 此处归入 parserErrors；引擎按 [hasErrors] + 两表 message 消费，语义等价。
 */
data class MacroParseResult(
    val document: MacroDocument?,
    val lexingErrors: List<MacroLexerError>,
    val parserErrors: List<MacroParserError>,
) {
    val hasErrors: Boolean get() = lexingErrors.isNotEmpty() || parserErrors.isNotEmpty()
}
