package com.mine.minechat.core.domain.prompt.macro.engine

// 宏引擎 token 类型表：与 ST MacroLexer.js 的 createToken 一一对应；stName 为 ST 侧原名（golden 对拍映射用）
enum class MacroTokenType(val stName: String) {
    // 无宏纯文本主体
    Plaintext("Plaintext"),

    // 紧贴 `{{` 前的单个字面 `{`（按文本输出）
    PlaintextOpenBrace("Plaintext.OpenBrace"),

    MacroStart("Macro.Start"),
    MacroFlag("Macro.Flag"),
    MacroFilterFlag("Macro.FilterFlag"),
    MacroDoubleSlash("Macro.DoubleSlash"),
    MacroIdentifier("Macro.Identifier"),

    // SKIPPED：标识符结束（空白/冒号前瞻/竖线大括号前瞻），推 macro_args 并弹出自身
    MacroEndOfIdentifier("Macro.EndOfIdentifier"),

    // SKIPPED：`}}` 前瞻空匹配，弹出当前模式
    MacroBeforeEnd("Macro.BeforeEnd"),
    MacroEnd("Macro.End"),

    ArgsDoubleColon("Args.DoubleColon"),
    ArgsColon("Args.Colon"),
    ArgsEquals("Args.Equals"),
    ArgsQuote("Args.Quote"),

    FilterEscapedPipe("Filter.EscapedPipe"),
    FilterPipe("Filter.Pipe"),
    FilterIdentifier("Filter.Identifier"),

    // SKIPPED：过滤器标识符结束，弹回 macro_filter_modifer（ST 拼写照录）
    FilterEndOfIdentifier("Filter.EndOfIdentifier"),

    // 参数/变量值内的一般标识符（不切模式，区别于 Macro.Identifier）
    Identifier("Identifier"),

    // SKIPPED
    WhiteSpace("WhiteSpace"),

    VarLocalPrefix("Var.LocalPrefix"),
    VarGlobalPrefix("Var.GlobalPrefix"),
    VarIdentifier("Var.Identifier"),
    VarIncrement("Var.Increment"),
    VarDecrement("Var.Decrement"),
    VarNullishCoalescingEquals("Var.NullishCoalescingEquals"),
    VarNullishCoalescing("Var.NullishCoalescing"),
    VarLogicalOrEquals("Var.LogicalOrEquals"),
    VarLogicalOr("Var.LogicalOr"),
    VarMinusEquals("Var.MinusEquals"),
    VarDoubleEquals("Var.DoubleEquals"),
    VarNotEquals("Var.NotEquals"),
    VarGreaterThanOrEqual("Var.GreaterThanOrEqual"),
    VarGreaterThan("Var.GreaterThan"),
    VarLessThanOrEqual("Var.LessThanOrEqual"),
    VarLessThan("Var.LessThan"),
    VarPlusEquals("Var.PlusEquals"),
    VarEquals("Var.Equals"),

    // 单字符兜底（macro_args / var_value 内）
    Unknown("Unknown"),

    // SKIPPED：空匹配弹模式，每模式永远最后
    ModePopper("ModePopper"),
}

// 单个词法 token：offset 0 基、endOffset 含末字符；line/column 1 基（对齐 chevrotain 语义，SKIPPED token 不在产物里）
data class MacroToken(
    val type: MacroTokenType,
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
)

// 词法错误：message 逐字节复刻 chevrotain ILexingError 原文格式
data class MacroLexerError(
    val offset: Int,
    val line: Int,
    val column: Int,
    val length: Int,
    val message: String,
)

// tokenize 结果：对应 ST MacroLexer.test() 返回的 ILexingResult
data class MacroLexResult(
    val tokens: List<MacroToken>,
    val errors: List<MacroLexerError>,
)
