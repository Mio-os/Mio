package com.mine.minechat.core.domain.prompt.macro.engine

import java.util.regex.Pattern

// 词法模式表：照录 ST MacroLexer.js 的 9 种模式（ST 拼写 macro_filter_modifer 原样照录）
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

// 单个 token 的词法规格：pattern 为 ST 正则原文，scan 为手写迭代扫描器（-1 = 失配）
// pushMode/popMode/skipped/emptyMatch 对应 chevrotain 的模式切换与跳过标记
internal data class MacroTokenSpec(
    val type: MacroTokenType,
    val pattern: Pattern? = null,
    val scan: ((String, Int) -> Int)? = null,
    val pushMode: MacroLexerMode? = null,
    val popMode: Boolean = false,
    val skipped: Boolean = false,
    val emptyMatch: Boolean = false,
)

// 模式 → token 规格表：顺序 = ST 声明序（首个命中，非最长匹配）；同一 token 跨模式共享同一 spec 实例
internal object MacroLexerSpec {

    // JS `\s` 字符类原文（Java `\s` 缺 Unicode 空白，手工对齐）
    private const val WS = """[\t\n\x0B\f\r    -     　﻿]"""

    // ST IDENTIFIER_LEXER_PATTERN（Macro/Filter/普通 Identifier 共用）
    private val IDENT = Pattern.compile("""[a-zA-Z][\w-_]*""")

    // ST EndOfIdentifier（Macro/Filter 两处同文）
    private val END_OF_IDENTIFIER = Pattern.compile("""(?:$WS+|(?=:{1,2})|(?=[|}]))""")

    // ST 变量简写标识符：不允许连字符结尾（避免吃掉 `--`）
    private val VAR_IDENT = Pattern.compile("""[a-zA-Z](?:[\w\-_]*[\w])?""")

    private fun spec(type: MacroTokenType, pattern: Pattern, push: MacroLexerMode? = null, pop: Boolean = false, skipped: Boolean = false) =
        MacroTokenSpec(type = type, pattern = pattern, pushMode = push, popMode = pop, skipped = skipped)

    private fun spec(type: MacroTokenType, regex: String, push: MacroLexerMode? = null, pop: Boolean = false, skipped: Boolean = false) =
        spec(type, Pattern.compile(regex), push, pop, skipped)

    // ---- 通用（ST Tokens.*）----
    // ST Plaintext 模式：手写迭代扫描（regex 对该量级会爆栈）；贪婪消费非 `{{` 文本，零长匹配 = 失配。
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

    // 全部去重 spec（跨模式共享实例），tokenize 会话按 MacroTokenType 建 matcher
    fun allSpecs(): List<MacroTokenSpec> = table.values.flatten().distinctBy { it.type }
}
