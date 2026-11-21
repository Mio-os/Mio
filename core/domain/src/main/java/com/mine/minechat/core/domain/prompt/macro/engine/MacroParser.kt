package com.mine.minechat.core.domain.prompt.macro.engine

// 宏解析器：ST MacroParser.js（chevrotain 9 规则）的手写递归下降移植，零第三方依赖
// 容错语义与 ST 观测量对齐：失配不消费、裸 Start 作纯文本零错误、resync 降级放行、对任何输入不抛异常
object MacroParser {

    // ST parseDocument：空输入短路，不经词法
    fun parseDocument(input: String): MacroParseResult {
        if (input.isEmpty()) {
            return MacroParseResult(null, emptyList(), listOf(MacroParserError("Input is empty", 0, 1, 1)))
        }
        val lexing = MacroLexer.tokenize(input)
        val session = Session(input, lexing.tokens)
        return MacroParseResult(session.document(), lexing.errors, session.errors)
    }

    // FIRST(macro 的 OR[variableExpr, macroBody])：窗口内首个非 flag token 命中此集 → document 走 macro 分支
    private val MACRO_PATH_FIRST = setOf(
        MacroTokenType.VarLocalPrefix,
        MacroTokenType.VarGlobalPrefix,
        MacroTokenType.MacroDoubleSlash,
        MacroTokenType.MacroIdentifier,
    )

    // FIRST(arguments)：OPTION(arguments) 进入 lookahead 的首集
    private val ARGUMENTS_FIRST = setOf(
        MacroTokenType.ArgsDoubleColon,
        MacroTokenType.ArgsColon,
        MacroTokenType.MacroStart,
        MacroTokenType.Identifier,
        MacroTokenType.Unknown,
        MacroTokenType.ArgsEquals,
        MacroTokenType.ArgsQuote,
    )

    // ST validArgumentTokens 的 token 部分（嵌套宏在循环里单独分支处理）
    private val ARGUMENT_ITEM_TOKENS = setOf(
        MacroTokenType.Identifier,
        MacroTokenType.Unknown,
        MacroTokenType.ArgsColon,
        MacroTokenType.ArgsEquals,
        MacroTokenType.ArgsQuote,
    )

    // FIRST(variableOperator)：15 运算符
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

    // 单次解析会话（tokens 为词法产物，SKIPPED token 不在流内）
    private class Session(private val input: String, private val tokens: List<MacroToken>) {
        var pos = 0
        val errors = ArrayList<MacroParserError>()

        // 最后实际消费 token 的结束偏移（未闭合宏 lastTokenEndOffset 来源）
        private var lastTokenEnd = -1

        private fun peek(): MacroToken? = tokens.getOrNull(pos)

        private fun consume(): MacroToken {
            val token = tokens[pos]
            pos++
            lastTokenEnd = token.endOffset
            return token
        }

        // macro / 裸 Start 作 plaintext 的双路分派判定（等价 chevrotain OR lookahead，窗口 = Start + 后 3 个 token）：
        // 跳过至多 3 个 flag（3 个占满 → 截断路径恒命中 macro）；否则首个非 flag token ∈ MACRO_PATH_FIRST → macro 分支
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

        // document = MANY(Plaintext | OpenBrace | macro | 裸 Macro.Start 作 plaintext)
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
                        // 文档级降级：语法未覆盖的 token 逐个记错放行，输出保留原文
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

        // macro = Macro.Start, MANY(flags), OR(variableExpr | macroBody), Macro.End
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

        // variableExpr = scope(`.`/`$`) + Var.Identifier + OPTION2(variableOperator)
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

        // variableValue = MANY2(macro | Identifier | Unknown)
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

        // arguments = OR[`::` + AT_LEAST_ONE_SEP(argument) | OPTION(`:`) + argumentAllowingColons]（按声明序，alt1 先试）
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

        // argument / argumentAllowingColons 条目循环（后者额外允许 `::`）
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

        // 记录解析错误；token=null 即 EOF（位置取输入末端）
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
