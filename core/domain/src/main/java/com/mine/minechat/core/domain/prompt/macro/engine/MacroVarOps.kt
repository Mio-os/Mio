package com.mine.minechat.core.domain.prompt.macro.engine

// 变量简写求值：ST MacroCstWalker.js 移植（15 运算符脱糖 + 惰性记忆值 + 16 分支执行），供宏引擎消费。

// ST 变量简写运算符（GET = 无运算符 `{{.x}}`；其余 15 个由运算符 token 脱糖）。
internal enum class VarOperation {
    GET, SET, INC, DEC, ADD, SUB,
    LOGICAL_OR, NULLISH_COALESCING, LOGICAL_OR_ASSIGN, NULLISH_COALESCING_ASSIGN,
    EQUALS, NOT_EQUALS, GREATER_THAN, GREATER_THAN_OR_EQUAL, LESS_THAN, LESS_THAN_OR_EQUAL,
}

// ST `() => ''`：无值表达式运算的惰性占位。
private val NO_VALUE_LAZY: () -> String = { "" }

// ST #evaluateVariableExpr：运算符 text 脱糖为 operation；值表达式包成惰性记忆。
internal fun evaluateVariableExpr(variable: MacroVariableExpr, context: EvaluationContext): String {
    var operation = VarOperation.GET // 无运算符（`{{.x}}` 裸读取）→ get
    var hasValueExpr = false
    val operator = variable.operator
    if (operator != null) {
        when (operator.operatorToken.text) {
            "++" -> operation = VarOperation.INC
            "--" -> operation = VarOperation.DEC
            "=" -> { operation = VarOperation.SET; hasValueExpr = true }
            "+=" -> { operation = VarOperation.ADD; hasValueExpr = true }
            "-=" -> { operation = VarOperation.SUB; hasValueExpr = true }
            "||" -> { operation = VarOperation.LOGICAL_OR; hasValueExpr = true }
            "??" -> { operation = VarOperation.NULLISH_COALESCING; hasValueExpr = true }
            "||=" -> { operation = VarOperation.LOGICAL_OR_ASSIGN; hasValueExpr = true }
            "??=" -> { operation = VarOperation.NULLISH_COALESCING_ASSIGN; hasValueExpr = true }
            "==" -> { operation = VarOperation.EQUALS; hasValueExpr = true }
            "!=" -> { operation = VarOperation.NOT_EQUALS; hasValueExpr = true }
            ">" -> { operation = VarOperation.GREATER_THAN; hasValueExpr = true }
            ">=" -> { operation = VarOperation.GREATER_THAN_OR_EQUAL; hasValueExpr = true }
            "<" -> { operation = VarOperation.LESS_THAN; hasValueExpr = true }
            "<=" -> { operation = VarOperation.LESS_THAN_OR_EQUAL; hasValueExpr = true }
        }
    }
    val lazyValue = if (hasValueExpr) createLazyValue(context, operator?.value) else NO_VALUE_LAZY
    return executeVariableOperation(variable.name, variable.isGlobal, operation, lazyValue, context.env, context.log)
}

// ST #createLazyValue：惰性 + 记忆化，只求值一次。
private fun createLazyValue(context: EvaluationContext, value: MacroVarValue?): () -> String {
    var cached = ""
    var resolved = false
    return {
        if (!resolved) {
            cached = evaluateVariableValue(value, context)
            resolved = true
        }
        cached
    }
}

// ST #executeVariableOperation：选仓库（global/local）+ 16 分支执行；set/add/sub 返回 ''，比较/等值返回 'true'/'false'。
internal fun executeVariableOperation(
    varName: String,
    isGlobal: Boolean,
    operation: VarOperation,
    lazyValue: () -> String,
    env: MacroEnv,
    log: MacroLog,
): String {
    val vars = if (isGlobal) env.variables.global else env.variables.local
    fun normalize(value: Any?): String = MacroEngine.normalizeMacroResult(value)
    fun isFalsy(value: Any?): Boolean =
        !MacroCoercion.jsTruthy(value) || MacroCoercion.isFalseBoolean(normalize(value))
    return when (operation) {
        VarOperation.GET -> normalize(vars.get(varName))
        VarOperation.SET -> { vars.set(varName, lazyValue()); "" }
        VarOperation.INC -> normalize(vars.inc(varName))
        VarOperation.DEC -> normalize(vars.dec(varName))
        VarOperation.ADD -> { vars.add(varName, lazyValue()); "" }
        VarOperation.SUB -> {
            val num = MacroCoercion.jsToNumber(lazyValue())
            if (!num.isNaN()) {
                vars.add(varName, -num)
            } else {
                log.log(
                    MacroLogKind.RuntimeWarning,
                    "Variable shorthand \"-=\" operator requires a numeric value, got: \"${lazyValue()}\"",
                )
            }
            ""
        }
        VarOperation.LOGICAL_OR -> {
            val current = vars.get(varName)
            if (isFalsy(current)) normalize(lazyValue()) else normalize(current)
        }
        VarOperation.NULLISH_COALESCING ->
            if (vars.has(varName)) normalize(vars.get(varName)) else normalize(lazyValue())
        VarOperation.LOGICAL_OR_ASSIGN -> {
            val current = vars.get(varName)
            if (isFalsy(current)) {
                vars.set(varName, lazyValue())
                normalize(lazyValue())
            } else {
                normalize(current)
            }
        }
        VarOperation.NULLISH_COALESCING_ASSIGN ->
            if (!vars.has(varName)) {
                vars.set(varName, lazyValue())
                normalize(lazyValue())
            } else {
                normalize(vars.get(varName))
            }
        VarOperation.EQUALS -> if (normalize(vars.get(varName)) == normalize(lazyValue())) "true" else "false"
        VarOperation.NOT_EQUALS -> if (normalize(vars.get(varName)) != normalize(lazyValue())) "true" else "false"
        VarOperation.GREATER_THAN, VarOperation.GREATER_THAN_OR_EQUAL,
        VarOperation.LESS_THAN, VarOperation.LESS_THAN_OR_EQUAL -> {
            val symbol = when (operation) {
                VarOperation.GREATER_THAN -> ">"
                VarOperation.GREATER_THAN_OR_EQUAL -> ">="
                VarOperation.LESS_THAN -> "<"
                else -> "<="
            }
            val currentNum = MacroCoercion.jsToNumberOf(vars.get(varName))
            val compareNum = MacroCoercion.jsToNumber(lazyValue())
            if (currentNum.isNaN() || compareNum.isNaN()) {
                // ST 消息插值 vars.get 原值（JS 模板 String() 语义 → jsStringOf）；lazyValue() 已是 String
                log.log(
                    MacroLogKind.RuntimeWarning,
                    "Variable shorthand \"$symbol\" operator requires numeric values. Got: " +
                        "\"${MacroCoercion.jsStringOf(vars.get(varName))}\" $symbol \"${lazyValue()}\"",
                )
                return "false"
            }
            val result = when (operation) {
                VarOperation.GREATER_THAN -> currentNum > compareNum
                VarOperation.GREATER_THAN_OR_EQUAL -> currentNum >= compareNum
                VarOperation.LESS_THAN -> currentNum < compareNum
                else -> currentNum <= compareNum
            }
            if (result) "true" else "false"
        }
    }
}

// ST #evaluateVariableValue：值表达式 → 文本；纯 token 切片 jsTrim，含嵌套宏则独立求值后拼接，最终整体 jsTrim。
private fun evaluateVariableValue(value: MacroVarValue?, context: EvaluationContext): String {
    if (value == null || value.items.isEmpty()) return ""
    val start = value.items.minOf { it.startOffset }
    val end = value.items.maxOf { it.endOffset }
    val text = context.text
    val nestedCalls = value.items.mapNotNull { (it as? MacroItemCall)?.call }
    if (nestedCalls.isEmpty()) return MacroCoercion.jsTrim(text.substring(start, end + 1))
    val result = StringBuilder()
    var cursor = start
    for (call in nestedCalls.sortedBy { it.startOffset }) {
        if (call.startOffset > cursor) result.append(text, cursor, call.startOffset)
        result.append(evaluateMacroNode(call, context))
        cursor = (call.endOffset ?: call.lastTokenEndOffset) + 1
    }
    if (cursor <= end) result.append(text, cursor, end + 1)
    return MacroCoercion.jsTrim(result.toString())
}
