package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 变量简写求值 —— ST `MacroCstWalker.js` 移植（三拆之三：15 运算符脱糖 + 惰性记忆值 + 16 分支执行）。
 * 文档级派发见 MacroEvalDispatch.kt，宏节点/嵌套内容见 MacroCallEval.kt。
 *
 * 结构差异：
 * - ST 的 env.variables 由 MacroEnvBuilder 接线浏览器全局 ctx.variables 表；此处 [MacroEnv.variables]
 *   由调用方注入（方案 §10.4 结构适配），env/log 显式入参；
 * - 运算符 switch 的 default 分支（ST 记 InternalError 'Lexer found macro operator that is not
 *   implemented'）与 executeVariableOperation 的 'Unknown variable shorthand operation' warning
 *   均不可达：运算符 token 词法封闭恰为 15 种（与 [VarOperation] 一一对应），不移植（禁冗余）。
 */

/** ST variable shorthand operation（GET = 无运算符 `{{.x}}`；其余 15 个由运算符 token 脱糖）。 */
internal enum class VarOperation {
    GET, SET, INC, DEC, ADD, SUB,
    LOGICAL_OR, NULLISH_COALESCING, LOGICAL_OR_ASSIGN, NULLISH_COALESCING_ASSIGN,
    EQUALS, NOT_EQUALS, GREATER_THAN, GREATER_THAN_OR_EQUAL, LESS_THAN, LESS_THAN_OR_EQUAL,
}

/** ST `() => ''`（无值表达式运算的惰性占位）。 */
private val NO_VALUE_LAZY: () -> String = { "" }

/** ST #evaluateVariableExpr：运算符 text → operation 脱糖；值表达式包成惰性记忆（仅需要时求值一次）。 */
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

/** ST #createLazyValue：惰性 + 记忆化（logicalOrAssign/nullishCoalescingAssign/sub-warning 会调两次，只求值一次）。 */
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

/**
 * ST #executeVariableOperation：选仓库（global/local）+ 16 分支执行。
 * normalize = MacroEngine.normalizeMacroResult；isFalsy = !jsTruthy || isFalseBoolean(normalize)
 *（ST variables.js 语义："false"/"off"/"0" 字符串亦视为假）。
 * set/add/sub 返回 ''（副作用运算）；比较/等值返回 'true'/'false' 字符串。
 */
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

/**
 * ST #evaluateVariableValue：值表达式 → 文本。无值节点/无条目 → ''；
 * 纯 token → 按 [min, max] 切片后 jsTrim；含嵌套宏 → 按 startOffset 排序拼接
 *（间隙原文切片 + 嵌套宏走 [evaluateMacroNode] 独立求值，**无 scopedContent 参数** ——
 * 变量值不支持 scoped 配对），最终整体 jsTrim（JS `.trim()` 语义）。
 */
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
