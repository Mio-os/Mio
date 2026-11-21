package com.mine.minechat.core.domain.prompt.macro.engine

// 宏解析语法树（AST）：文档/调用/参数/变量表达式节点，带原文偏移，供求值器消费
// 偏移为相对输入文本的绝对位置且 endOffset 含末字符；异常形态走降级（见各字段注释）

// 文档/参数/变量值条目：文本 token 或嵌套宏调用
sealed interface MacroItem {
    val startOffset: Int
    val endOffset: Int
}

// 条目 = 普通 token
data class MacroItemToken(val token: MacroToken) : MacroItem {
    override val startOffset: Int get() = token.startOffset
    override val endOffset: Int get() = token.endOffset
}

// 条目 = 嵌套宏调用
data class MacroItemCall(val call: MacroCall) : MacroItem {
    override val startOffset: Int get() = call.startOffset
    override val endOffset: Int get() = call.endOffset ?: call.lastTokenEndOffset
}

// 解析产物文档（items 按偏移升序）
data class MacroDocument(val items: List<MacroItem>)

// 单次宏调用；variable 非空时 identifier/arguments 必为空（语法互斥）
data class MacroCall(
    // `{{` token
    val startToken: MacroToken,
    // `}}` token；null = 未闭合降级
    val endToken: MacroToken?,
    // 标志原始 token（`!?~#/` + `>`）按出现序
    val flags: List<MacroToken>,
    // 宏名 token 或 `//` 注释宏；null = 降级缺失
    val identifier: MacroToken?,
    // 参数列表；null = 无参数
    val arguments: MacroArguments?,
    // 变量表达式分支（`.x`/`$x` 简写）
    val variable: MacroVariableExpr?,
    // 最后实际消费 token 的结束偏移（未闭合宏兜底）
    val lastTokenEndOffset: Int,
) {
    val startOffset: Int get() = startToken.startOffset

    // 完整宏的结束偏移（含）；null = 未闭合
    val endOffset: Int? get() = endToken?.endOffset

    // 具名宏名称（缺失时 ''；`//` 为注释宏）
    val name: String get() = identifier?.text ?: ""
}

// 宏调用的参数列表
data class MacroArguments(val args: List<MacroArgument>)

// 单个参数（可为空，items 空时 location 为 null）
data class MacroArgument(val items: List<MacroItem>) {
    // 子项最小 start / 最大 end（含）；items 空则 null
    val location: IntRange?
        get() = if (items.isEmpty()) null else items.minOf { it.startOffset }..items.maxOf { it.endOffset }
}

// 变量表达式（`.x`/`$x` 简写：作用域前缀 + 名称 + 可选运算符）
data class MacroVariableExpr(
    // `.`（局部）/ `$`（全局）前缀 token
    val scopeToken: MacroToken,
    // 名称 token；null = 降级缺失（名称 ''）
    val nameToken: MacroToken?,
    val operator: MacroVarOperator?,
) {
    // 无 LocalPrefix 即全局
    val isGlobal: Boolean get() = scopeToken.type == MacroTokenType.VarGlobalPrefix
    val name: String get() = nameToken?.text ?: ""
}

// 变量运算符（15 种）；value 非空 ⟺ 值运算符，`++`/`--` 为 null
data class MacroVarOperator(
    val operatorToken: MacroToken,
    val value: MacroVarValue?,
)

// 变量运算符的值（可为空）
data class MacroVarValue(val items: List<MacroItem>)

// 解析错误（引擎只消费计数与 message → warning）
data class MacroParserError(val message: String, val offset: Int, val line: Int, val column: Int)

// 解析结果：文档 + 词法/解析错误表
data class MacroParseResult(
    val document: MacroDocument?,
    val lexingErrors: List<MacroLexerError>,
    val parserErrors: List<MacroParserError>,
) {
    val hasErrors: Boolean get() = lexingErrors.isNotEmpty() || parserErrors.isNotEmpty()
}
