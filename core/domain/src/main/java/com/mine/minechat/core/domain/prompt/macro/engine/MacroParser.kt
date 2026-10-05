package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏解析器 —— ST `MacroParser.js`（chevrotain CstParser，9 规则，recoveryEnabled）手写递归下降移植
 * （方案 §10.2/D2，零第三方依赖）。规则映射：
 *
 * | ST 规则 | 落点 |
 * |---|---|
 * | document | [Session.document] |
 * | macro | [Session.macro] |
 * | macroBody（identifier + OPTION(arguments)） | [Session.macro] 内联（AST 拍平 macroBody 层） |
 * | variableExpr / variableOperator / variableValue | [Session.variableExpr] / [Session.variableValue] |
 * | arguments / argument / argumentAllowingColons | [Session.parseArguments] / [Session.argumentItems] |
 *
 * 容错语义（chevrotain recovery 不逐字节复刻，观测量对齐 —— 方案 §7）：
 * - CONSUME 失配不消费当前 token：Macro.End 缺失 → endToken=null（等价单 token 插入
 *   isInsertedInRecovery，阶段 3 Walker 展平为纯文本）；Var.Identifier 缺失 → nameToken=null；
 * - document 的 MacroStart 双路分派 = chevrotain OR lookahead（maxLookahead=4）等价复刻：
 *   窗口内首个非 flag token 命中 FIRST(macroBody|variableExpr)、或 3 个 flag 占满窗口（截断路径）
 *   → macro 分支；否则走 ST 第 4 分支 CONSUME(Macro.Start, LABEL:'plaintext') 裸 Start 作
 *   纯文本且**零错误**（[Session.macroPathAhead]，golden `Test {{§§ hehe` 实证）；
 * - OR 无可行分支（NoViableAlt）→ 记错并降级继续（identifier=null；macroBody 内 OPTION(arguments)
 *   仍按 lookahead 尝试，与 ST resync 后行为一致，如 `{{ {{x}}` 的嵌套宏仍被收为参数）；
 * - resync 丢弃 token → 文档级逐 token 放行（else 分支），输出同样保留原文，如 `{{a|filter}}`
 *   （ST 语法无过滤器分支，求值层未实现 —— D4）；
 * - 引擎对任何输入永不抛异常：错误只记录（ST parseDocument 同样只返回不 throw）。
 * - `MacroParser.test()`（macro 规则单入口，仅 CST 投影 e2e 消费）不移植 —— 禁冗余。
 */
object MacroParser {

    /** ST parseDocument：空输入短路（cst=null + 'Input is empty'，不经词法）。 */
    fun parseDocument(input: String): MacroParseResult {
        if (input.isEmpty()) {
            return MacroParseResult(null, emptyList(), listOf(MacroParserError("Input is empty", 0, 1, 1)))
        }
        val lexing = MacroLexer.tokenize(input)
        val session = Session(input, lexing.tokens)
        return MacroParseResult(session.document(), lexing.errors, session.errors)
    }

    /** FIRST(macro 的 OR[variableExpr, macroBody])：lookahead 窗口内首个非 flag token 命中此集 → document 走 macro 分支。 */
    private val MACRO_PATH_FIRST = setOf(
        MacroTokenType.VarLocalPrefix,
        MacroTokenType.VarGlobalPrefix,
        MacroTokenType.MacroDoubleSlash,
        MacroTokenType.MacroIdentifier,
    )

    /** FIRST(arguments)：OPTION(arguments) 进入 lookahead（alt1 `::` ∪ alt2 OPTION(`:`)+AT_LEAST_ONE 首集）。 */
    private val ARGUMENTS_FIRST = setOf(
        MacroTokenType.ArgsDoubleColon,
        MacroTokenType.ArgsColon,
        MacroTokenType.MacroStart,
        MacroTokenType.Identifier,
        MacroTokenType.Unknown,
        MacroTokenType.ArgsEquals,
        MacroTokenType.ArgsQuote,
    )

    /** ST validArgumentTokens 的 token 部分（嵌套宏在循环里单独分支处理）。 */
    private val ARGUMENT_ITEM_TOKENS = setOf(
        MacroTokenType.Identifier,
        MacroTokenType.Unknown,
        MacroTokenType.ArgsColon,
        MacroTokenType.ArgsEquals,
        MacroTokenType.ArgsQuote,
    )

    /** FIRST(variableOperator)：15 运算符。 */
    private val VARIABLE_OPERATORS = setOf(
        MacroTokenType.VarIncrement,
        MacroTokenType.VarDecrement,
        MacroTokenType.VarNullishCoalescingEquals,
        MacroTokenType.VarNullishCoalescing,
        MacroTokenType.VarLogicalOrEquals,
        MacroTokenType.VarLogicalOr,
        MacroTokenType.VarMinusEquals,
        MacroTokenType.VarDoubleEquals,
        MacroTokenType.VarNotEquals,
        MacroTokenType.VarGreaterThanOrEqual,
        MacroTokenType.VarGreaterThan,
        MacroTokenType.VarLessThanOrEqual,
        MacroTokenType.VarLessThan,
        MacroTokenType.VarPlusEquals,
        MacroTokenType.VarEquals,
    )

    /** 单次解析会话（tokens 为 [MacroLexer.tokenize] 产物；SKIPPED token 不在流内）。 */
    private class Session(private val input: String, private val tokens: List<MacroToken>) {
        var pos = 0
        val errors = ArrayList<MacroParserError>()

        /** 最后实际消费 token 的结束偏移（未闭合宏 [MacroCall.lastTokenEndOffset] 来源）。 */
        private var lastTokenEnd = -1

        private fun peek(): MacroToken? = tokens.getOrNull(pos)

        private fun consume(): MacroToken {
            val token = tokens[pos]
            pos++
            lastTokenEnd = token.endOffset
            return token
        }

        /**
         * document 第 3 分支（macro）/ 第 4 分支（裸 Start 作 plaintext）的等价判定 ——
         * chevrotain OR lookahead（maxLookahead=4，窗口 = Start + 后 3 个 token）：
         * - 窗口内跳过至多 3 个 MacroFlag/MacroFilterFlag；3 个 flag 占满窗口 → 截断路径
         *   [Start,F,F,F] 恒命中 macro 分支（MANY 展开耗尽 lookahead，后随任意）；
         * - 否则首个非 flag token ∈ [MACRO_PATH_FIRST] → macro 分支；
         * - 其余（Plaintext/MacroStart/MacroEnd/EOF…）→ 第 4 分支，零错误。
         * golden 实证：`Test {{§§ hehe`、`Test {{&& hehe {{user}}`、`{{{{char}}` 零警告；
         * `Test {{ hehe`（Identifier 命中 macro 分支 → 缺 End 记错）行为不变。
         */
        private fun macroPathAhead(): Boolean {
            var i = pos + 1
            var flags = 0
            while (flags < 3 && i < tokens.size &&
                (tokens[i].type == MacroTokenType.MacroFlag || tokens[i].type == MacroTokenType.MacroFilterFlag)
            ) {
                i++
                flags++
            }
            if (flags == 3) return true
            val next = tokens.getOrNull(i)?.type ?: return false
            return next in MACRO_PATH_FIRST
        }

        /** document = MANY(Plaintext | Plaintext.OpenBrace | macro | 裸 Macro.Start 作 plaintext)；MacroStart 分派见 [macroPathAhead]。 */
        fun document(): MacroDocument {
            val items = ArrayList<MacroItem>()
            while (pos < tokens.size) {
                val token = peek()!!
                when (token.type) {
                    MacroTokenType.Plaintext, MacroTokenType.PlaintextOpenBrace -> {
                        consume()
                        items += MacroItemToken(token)
                    }
                    MacroTokenType.MacroStart ->
                        if (macroPathAhead()) {
                            items += MacroItemCall(macro())
                        } else {
                            // ST 第 4 分支 CONSUME(Macro.Start, { LABEL: 'plaintext' })：裸 Start 作纯文本，零错误
                            items += MacroItemToken(consume())
                        }
                    else -> {
                        // 文档级降级（等价 ST resync 丢弃后按原文间隙回填，输出一致）：
                        // 语法未覆盖的 token 逐个记错放行，如 `{{a|filter}}` 的过滤器 token 流、
                        // 或裸 Start 走第 4 分支后遗留在文档流里的落单 flag/Macro.End（ST 同样逐个记错）。
                        errorAt(
                            token,
                            "Expecting: one of these possible Token sequences: " +
                                "[Plaintext] [Plaintext.OpenBrace] [Macro.Start] but found: '${token.text}'",
                        )
                        consume()
                        items += MacroItemToken(token)
                    }
                }
            }
            return MacroDocument(items)
        }

        /** macro = Macro.Start, MANY(flags), OR(variableExpr | macroBody), Macro.End。 */
        fun macro(): MacroCall {
            val start = consume() // 调用点保证 MacroStart（document / 参数项 / 变量值项）
            val flags = ArrayList<MacroToken>()
            while (peek()?.type == MacroTokenType.MacroFlag || peek()?.type == MacroTokenType.MacroFilterFlag) {
                flags += consume()
            }
            var identifier: MacroToken? = null
            var variable: MacroVariableExpr? = null
            var arguments: MacroArguments? = null
            val next = peek()
            if (next?.type == MacroTokenType.VarLocalPrefix || next?.type == MacroTokenType.VarGlobalPrefix) {
                variable = variableExpr()
            } else {
                if (next?.type == MacroTokenType.MacroIdentifier || next?.type == MacroTokenType.MacroDoubleSlash) {
                    identifier = consume()
                } else {
                    errorAt(
                        next,
                        "Expecting: one of these possible Token sequences: " +
                            "[Macro.DoubleSlash] [Macro.Identifier] [Var.LocalPrefix] [Var.GlobalPrefix] " +
                            "but found: '${next?.text ?: ""}'",
                    )
                }
                // OPTION(arguments) 在 identifier 缺失时仍尝试（ST：NoViableAlt resync 后照常进入 OPTION）。
                val ahead = peek()?.type
                if (ahead != null && ahead in ARGUMENTS_FIRST) arguments = parseArguments()
            }
            val end = if (peek()?.type == MacroTokenType.MacroEnd) {
                consume()
            } else {
                errorAt(peek(), "Expecting token of type --> Macro.End <-- but found --> '${peek()?.text ?: ""}' <--")
                null
            }
            return MacroCall(start, end, flags, identifier, arguments, variable, lastTokenEnd)
        }

        /** variableExpr = scope(`.`/`$`) + Var.Identifier + OPTION2(variableOperator)。 */
        private fun variableExpr(): MacroVariableExpr {
            val scope = consume() // 调用点保证 Var 前缀
            val name = if (peek()?.type == MacroTokenType.VarIdentifier) {
                consume()
            } else {
                errorAt(peek(), "Expecting token of type --> Var.Identifier <-- but found --> '${peek()?.text ?: ""}' <--")
                null
            }
            val next = peek()
            val operator = if (next != null && next.type in VARIABLE_OPERATORS) {
                consume()
                // `++`/`--` 无值；13 值运算符必跟 variableValue（MANY2 可为空 —— `{{.x =}}`）
                val value = if (next.type == MacroTokenType.VarIncrement || next.type == MacroTokenType.VarDecrement) {
                    null
                } else {
                    variableValue()
                }
                MacroVarOperator(next, value)
            } else {
                null
            }
            return MacroVariableExpr(scope, name, operator)
        }

        /** variableValue = MANY2(macro | Identifier | Unknown)。 */
        private fun variableValue(): MacroVarValue {
            val items = ArrayList<MacroItem>()
            while (true) {
                val token = peek() ?: break
                when (token.type) {
                    MacroTokenType.MacroStart -> items += MacroItemCall(macro())
                    MacroTokenType.Identifier, MacroTokenType.Unknown -> items += MacroItemToken(consume())
                    else -> break
                }
            }
            return MacroVarValue(items)
        }

        /** arguments = OR[`::` + AT_LEAST_ONE_SEP(argument) | OPTION(`:`) + argumentAllowingColons]（OR 按声明序，alt1 先试）。 */
        private fun parseArguments(): MacroArguments {
            val args = ArrayList<MacroArgument>()
            if (peek()!!.type == MacroTokenType.ArgsDoubleColon) {
                consume() // separator `::`
                args += MacroArgument(argumentItems(allowDoubleColon = false)) // AT_LEAST_ONE_SEP 首个 DEF（MANY 可空）
                while (peek()?.type == MacroTokenType.ArgsDoubleColon) {
                    consume() // SEP
                    args += MacroArgument(argumentItems(allowDoubleColon = false))
                }
            } else {
                if (peek()?.type == MacroTokenType.ArgsColon) consume() // OPTION(`:`)
                val items = argumentItems(allowDoubleColon = true)
                if (items.isEmpty()) {
                    // AT_LEAST_ONE 违例（如 `{{a:}}`）：记错并零参数（ST：arguments 节点仅 separator 无 argument 子节点）。
                    errorAt(peek(), "Expecting: at least one argument token but found: '${peek()?.text ?: ""}'")
                } else {
                    args += MacroArgument(items)
                }
            }
            return MacroArguments(args)
        }

        /** argument / argumentAllowingColons 条目循环（后者额外允许 `::`，ST IGNORE_AMBIGUITIES 注所述的排除语义）。 */
        private fun argumentItems(allowDoubleColon: Boolean): List<MacroItem> {
            val items = ArrayList<MacroItem>()
            while (true) {
                val token = peek() ?: break
                when {
                    token.type == MacroTokenType.MacroStart -> items += MacroItemCall(macro())
                    token.type == MacroTokenType.ArgsDoubleColon ->
                        if (allowDoubleColon) items += MacroItemToken(consume()) else return items
                    token.type in ARGUMENT_ITEM_TOKENS -> items += MacroItemToken(consume())
                    else -> return items
                }
            }
            return items
        }

        /** 记录解析错误；token=null 即 EOF（位置取输入末端，列号 1 基）。 */
        private fun errorAt(token: MacroToken?, message: String) {
            if (token != null) {
                errors += MacroParserError(message, token.startOffset, token.startLine, token.startColumn)
            } else {
                val line = input.count { it == '\n' } + 1
                val column = input.length - input.lastIndexOf('\n')
                errors += MacroParserError(message, input.length, line, column)
            }
        }
    }
}
