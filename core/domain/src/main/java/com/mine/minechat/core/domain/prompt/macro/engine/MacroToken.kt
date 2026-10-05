package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 新宏引擎 token 类型表 —— 与 ST `MacroLexer.js` 的 createToken 一一对应（最高参照）。
 *
 * [stName] 为 ST 侧原名（chevrotain tokenType.name），golden 对拍经
 * `macro-engine/token_name_map.json` 以本名映射比对（方案 §6 Gate L）。
 * 死代码 `Tokens.Text`（ST :157 定义但未被任何模式引用）不移植（方案 §10.1）。
 */
enum class MacroTokenType(val stName: String) {
    /** 无宏纯文本主体 `(?:[^{]|\{(?!\{))+` */
    Plaintext("Plaintext"),

    /** 紧贴 `{{` 前的单个字面 `{`（按文本输出） */
    PlaintextOpenBrace("Plaintext.OpenBrace"),

    MacroStart("Macro.Start"),
    MacroFlag("Macro.Flag"),
    MacroFilterFlag("Macro.FilterFlag"),
    MacroDoubleSlash("Macro.DoubleSlash"),
    MacroIdentifier("Macro.Identifier"),

    /** SKIPPED：标识符结束（空白/冒号前瞻/竖线大括号前瞻），推 macro_args 并弹出自身 */
    MacroEndOfIdentifier("Macro.EndOfIdentifier"),

    /** SKIPPED：`}}` 前瞻空匹配，弹出当前模式 */
    MacroBeforeEnd("Macro.BeforeEnd"),
    MacroEnd("Macro.End"),

    ArgsDoubleColon("Args.DoubleColon"),
    ArgsColon("Args.Colon"),
    ArgsEquals("Args.Equals"),
    ArgsQuote("Args.Quote"),

    FilterEscapedPipe("Filter.EscapedPipe"),
    FilterPipe("Filter.Pipe"),
    FilterIdentifier("Filter.Identifier"),

    /** SKIPPED：过滤器标识符结束，弹回 macro_filter_modifer（ST 拼写照录） */
    FilterEndOfIdentifier("Filter.EndOfIdentifier"),

    /** 参数/变量值内的一般标识符（不切模式，区别于 Macro.Identifier） */
    Identifier("Identifier"),

    /** SKIPPED */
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

    /** 单字符兜底 `([^}]|\}(?!\}))`（macro_args / var_value 内） */
    Unknown("Unknown"),

    /** SKIPPED：空匹配弹模式，每模式永远最后（chevrotain DANGER ZONE token） */
    ModePopper("ModePopper"),
}

/**
 * 单个词法 token。位置字段对齐 chevrotain 语义（阶段 2 parser nodeLocationTracking:'full' 用）：
 * offset 0 基、[endOffset] 含末字符；line/column 1 基、[endColumn] 为末字符所在列。
 * SKIPPED token 不会出现在产物里（chevrotain 同）。
 */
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

/** 词法错误，对应 chevrotain `ILexingError`；[message] 逐字节复刻其原文格式。 */
data class MacroLexerError(
    val offset: Int,
    val line: Int,
    val column: Int,
    val length: Int,
    val message: String,
)

/** tokenize 结果，对应 ST `MacroLexer.test()` 返回的 ILexingResult（groups 恒空，不移植）。 */
data class MacroLexResult(
    val tokens: List<MacroToken>,
    val errors: List<MacroLexerError>,
)
