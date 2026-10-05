package com.mine.minechat.core.domain.prompt.macro.engine

import java.util.regex.Pattern

/**
 * 词法模式（ST `MacroLexer.js` `modes` 9 种照录，方案 §10.1）。
 * ST 拼写 `macro_filter_modifer`（少个 i）照录，便于与 ST 源码逐行对照。
 */
internal enum class MacroLexerMode {
    PLAINTEXT,
    MACRO_DEF,
    MACRO_IDENTIFIER_END,
    MACRO_ARGS,
    MACRO_FILTER_MODIFER,
    MACRO_FILTER_MODIFIER_END,
    VAR_IDENTIFIER,
    VAR_AFTER_IDENTIFIER,
    VAR_VALUE,
}

/**
 * 单个 token 的词法规格（chevrotain createToken + enter/exits/using 标记的落点）：
 * [pattern] 为 ST 正则原文翻译；[scan] 为手写迭代扫描器（返回匹配结束偏移，-1 = 失配；
 * 用于 java.util.regex 会按迭代深度递归爆栈的量词组模式——见 [MacroLexerSpec] 的 plaintext）；
 * [pushMode]=PUSH_MODE、[popMode]=POP_MODE（两者同真 = 先弹后推，
 * 即 ST enter(..., {andExits})）、[skipped]=Lexer.SKIPPED、[emptyMatch]=ModePopper 专用空匹配。
 */
internal data class MacroTokenSpec(
    val type: MacroTokenType,
    val pattern: Pattern? = null,
    val scan: ((String, Int) -> Int)? = null,
    val pushMode: MacroLexerMode? = null,
    val popMode: Boolean = false,
    val skipped: Boolean = false,
    val emptyMatch: Boolean = false,
)

/**
 * 模式 → token 规格表（顺序 = ST `Def.modes` 声明序，chevrotain 按声明序首个命中，非最长匹配）。
 * 同一 token 跨模式共享同一 spec 实例（ST token 定义为全局对象，enter/exits 是全局标记）。
 */
internal object MacroLexerSpec {

    /** JS `\s` 字符类原文（Java `\s` 缺 Unicode 空白，手工对齐；ST 为标准）。 */
    private const val WS = """[\t\n\x0B\f\r    -     　﻿]"""

    /** ST IDENTIFIER_LEXER_PATTERN `[a-zA-Z][\w-_]*`（Macro.Identifier / Filter.Identifier / Identifier 共用）。 */
    private val IDENT = Pattern.compile("""[a-zA-Z][\w-_]*""")

    /** ST EndOfIdentifier `(?:\s+|(?=:{1,2})|(?=[|}]))`（Macro/Filter 两处同文）。 */
    private val END_OF_IDENTIFIER = Pattern.compile("""(?:$WS+|(?=:{1,2})|(?=[|}]))""")

    /** ST MACRO_VARIABLE_SHORTHAND_PATTERN：不允许连字符结尾（避免吃掉 `--`）。 */
    private val VAR_IDENT = Pattern.compile("""[a-zA-Z](?:[\w\-_]*[\w])?""")

    private fun spec(type: MacroTokenType, pattern: Pattern, push: MacroLexerMode? = null, pop: Boolean = false, skipped: Boolean = false) =
        MacroTokenSpec(type = type, pattern = pattern, pushMode = push, popMode = pop, skipped = skipped)

    private fun spec(type: MacroTokenType, regex: String, push: MacroLexerMode? = null, pop: Boolean = false, skipped: Boolean = false) =
        spec(type, Pattern.compile(regex), push, pop, skipped)

    // ---- 通用（ST Tokens.*）----
    /**
     * ST Plaintext `(?:[^{]|\{(?!\{))+`（MacroLexer.js）——**手写迭代，非正则**（SOE 移植修复）：
     * java.util.regex 对「量词组 + 择一」编译为 Loop 递归（GroupHead→Branch→CharProperty→
     * BranchConn→GroupTail→Loop），每消费一个字符加深一层栈帧，长段无花括号纯文本（数千字符，
     * 真实角色卡消息常态）即溢默认栈；V8/Irregexp 对同型编译为迭代循环，ST 原版无此问题。
     * 扫描语义与正则逐字节等价：贪婪消费任意非 `{` 字符、以及后不跟 `{` 的 `{`（含 `{` 位于
     * EOF——负前瞻在 EOF 成立）；遇 `{{` 或 EOF 停；起点即 `{{` 时零长 = 失配（-1，
     * firstMatch 顺延下一 spec）。
     */
    private val plaintext = MacroTokenSpec(
        type = MacroTokenType.Plaintext,
        scan = { input, from ->
            var i = from
            while (i < input.length) {
                if (input[i] == '{' && i + 1 < input.length && input[i + 1] == '{') break
                i++
            }
            if (i == from) -1 else i
        },
    )
    private val openBrace = spec(MacroTokenType.PlaintextOpenBrace, """\{(?=\{\{)""")
    private val macroStart = spec(MacroTokenType.MacroStart, """\{\{""", push = MacroLexerMode.MACRO_DEF)
    private val whiteSpace = spec(MacroTokenType.WhiteSpace, """$WS+""", skipped = true)
    private val beforeEnd = spec(MacroTokenType.MacroBeforeEnd, """(?=\}\})""", pop = true, skipped = true)
    private val identifier = spec(MacroTokenType.Identifier, IDENT)
    private val unknown = spec(MacroTokenType.Unknown, """([^}]|\}(?!\}))""")
    private val modePopper = MacroTokenSpec(MacroTokenType.ModePopper, popMode = true, skipped = true, emptyMatch = true)

    // ---- macro_def（ST Tokens.Macro.* / Tokens.Var.*Prefix）----
    private val macroEnd = spec(MacroTokenType.MacroEnd, """\}\}""", pop = true)
    private val doubleSlash = spec(MacroTokenType.MacroDoubleSlash, """//""", push = MacroLexerMode.MACRO_ARGS)
    private val localPrefix = spec(MacroTokenType.VarLocalPrefix, """\.""", push = MacroLexerMode.VAR_IDENTIFIER)
    private val globalPrefix = spec(MacroTokenType.VarGlobalPrefix, """\$""", push = MacroLexerMode.VAR_IDENTIFIER)
    private val flags = spec(MacroTokenType.MacroFlag, """[!?~#/]""")
    private val filterFlag = spec(MacroTokenType.MacroFilterFlag, """>""")
    private val macroIdentifier = spec(MacroTokenType.MacroIdentifier, IDENT, push = MacroLexerMode.MACRO_IDENTIFIER_END)
    private val endOfIdentifier = spec(MacroTokenType.MacroEndOfIdentifier, END_OF_IDENTIFIER, push = MacroLexerMode.MACRO_ARGS, pop = true, skipped = true)

    // ---- macro_args（ST Tokens.Args.* / Tokens.Filter.*）----
    private val escapedPipe = spec(MacroTokenType.FilterEscapedPipe, """\\\|""")
    private val pipe = spec(MacroTokenType.FilterPipe, """\|""", push = MacroLexerMode.MACRO_FILTER_MODIFER)
    private val argsDoubleColon = spec(MacroTokenType.ArgsDoubleColon, """::""")
    private val argsColon = spec(MacroTokenType.ArgsColon, """:""")
    private val argsEquals = spec(MacroTokenType.ArgsEquals, """=""")
    private val argsQuote = spec(MacroTokenType.ArgsQuote, "\"")
    private val filterIdentifier = spec(MacroTokenType.FilterIdentifier, IDENT, push = MacroLexerMode.MACRO_FILTER_MODIFIER_END, pop = true)
    private val filterEndOfIdentifier = spec(MacroTokenType.FilterEndOfIdentifier, END_OF_IDENTIFIER, pop = true, skipped = true)

    // ---- var_identifier / var_after_identifier（ST Tokens.Var.*；值运算符先弹后推 var_value）----
    private val varIdentifier = spec(MacroTokenType.VarIdentifier, VAR_IDENT, push = MacroLexerMode.VAR_AFTER_IDENTIFIER, pop = true)
    private fun valueOp(type: MacroTokenType, regex: String) = spec(type, regex, push = MacroLexerMode.VAR_VALUE, pop = true)
    private val increment = spec(MacroTokenType.VarIncrement, """\+\+""")
    private val decrement = spec(MacroTokenType.VarDecrement, """--""")
    private val nullishCoalescingEquals = valueOp(MacroTokenType.VarNullishCoalescingEquals, """\?\?=""")
    private val nullishCoalescing = valueOp(MacroTokenType.VarNullishCoalescing, """\?\?""")
    private val logicalOrEquals = valueOp(MacroTokenType.VarLogicalOrEquals, """\|\|=""")
    private val logicalOr = valueOp(MacroTokenType.VarLogicalOr, """\|\|""")
    private val minusEquals = valueOp(MacroTokenType.VarMinusEquals, """-=""")
    private val doubleEquals = valueOp(MacroTokenType.VarDoubleEquals, """==""")
    private val notEquals = valueOp(MacroTokenType.VarNotEquals, "!=")
    private val greaterThanOrEqual = valueOp(MacroTokenType.VarGreaterThanOrEqual, """>=""")
    private val greaterThan = valueOp(MacroTokenType.VarGreaterThan, """>""")
    private val lessThanOrEqual = valueOp(MacroTokenType.VarLessThanOrEqual, """<=""")
    private val lessThan = valueOp(MacroTokenType.VarLessThan, """<""")
    private val plusEquals = valueOp(MacroTokenType.VarPlusEquals, """\+=""")
    private val varEquals = valueOp(MacroTokenType.VarEquals, """=""")

    private val table: Map<MacroLexerMode, List<MacroTokenSpec>> = mapOf(
        MacroLexerMode.PLAINTEXT to listOf(plaintext, openBrace, macroStart),
        MacroLexerMode.MACRO_DEF to listOf(
            macroEnd, doubleSlash, localPrefix, globalPrefix, flags, filterFlag, whiteSpace, macroIdentifier, modePopper,
        ),
        MacroLexerMode.MACRO_IDENTIFIER_END to listOf(beforeEnd, endOfIdentifier),
        MacroLexerMode.MACRO_ARGS to listOf(
            macroStart, escapedPipe, pipe, argsDoubleColon, argsColon, argsEquals, argsQuote,
            identifier, whiteSpace, unknown, modePopper,
        ),
        MacroLexerMode.MACRO_FILTER_MODIFER to listOf(whiteSpace, filterIdentifier),
        MacroLexerMode.MACRO_FILTER_MODIFIER_END to listOf(beforeEnd, filterEndOfIdentifier),
        MacroLexerMode.VAR_IDENTIFIER to listOf(whiteSpace, varIdentifier, modePopper),
        MacroLexerMode.VAR_AFTER_IDENTIFIER to listOf(
            whiteSpace, increment, decrement, nullishCoalescingEquals, nullishCoalescing,
            logicalOrEquals, logicalOr, minusEquals, doubleEquals, notEquals,
            greaterThanOrEqual, greaterThan, lessThanOrEqual, lessThan, plusEquals, varEquals,
            beforeEnd, modePopper,
        ),
        MacroLexerMode.VAR_VALUE to listOf(macroStart, identifier, whiteSpace, unknown, modePopper),
    )

    fun specsOf(mode: MacroLexerMode): List<MacroTokenSpec> = table.getValue(mode)

    /** 全部去重 spec（跨模式共享实例），tokenize 会话按 [MacroTokenType] 建 matcher。 */
    fun allSpecs(): List<MacroTokenSpec> = table.values.flatten().distinctBy { it.type }
}
