package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEngine
import com.mine.minechat.core.domain.prompt.macro.engine.MacroItemCall
import com.mine.minechat.core.domain.prompt.macro.engine.MacroParser
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

// {{if}}/{{else}} 条件分支宏：ST core-macros.js 移植，handler 顺序与 ST 逐字节对照
internal fun registerIfElseMacros(registry: MacroRegistry) {

    registry.registerMacro("if", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = "condition"),
            MacroUnnamedArgDef(name = "content"),
        )),
        delayArgResolution = true,
        handler = { ctx ->
            val rawCondition = ctx.unnamedArgs[0]
            val rawContent = ctx.unnamedArgs[1]

            var inverted = false
            var condition = rawCondition
            if (INVERT_TEST.containsMatchIn(rawCondition)) {
                inverted = true
                condition = INVERT_STRIP.replaceFirst(rawCondition, "")
            }

            condition = ctx.resolve(condition)

            val shorthand = VAR_SHORTHAND.matchEntire(condition)
            if (shorthand != null) {
                val varMacro = if (shorthand.groupValues[1] == ".") "getvar" else "getglobalvar"
                condition = ctx.resolve("{{$varMacro::${shorthand.groupValues[2]}}}")
            } else {
                val macroDef = registry.getPrimaryMacro(condition)
                if (macroDef != null && macroDef.minArgs == 0) {
                    condition = ctx.resolve("{{$condition}}")
                }
            }

            var isFalsy = condition.isEmpty() || MacroCoercion.isFalseBoolean(condition)
            if (inverted) isFalsy = !isFalsy

            val (thenBranch, elseBranch) = splitOnTopLevelElse(rawContent)
            val chosenBranch = if (!isFalsy) thenBranch else elseBranch
            if (chosenBranch == null) {
                "" // ST chosenBranch === undefined → ''
            } else {
                var result = ctx.resolve(chosenBranch)
                if (!ctx.flags.preserveWhitespace) {
                    result = ctx.trimContent(result)
                }
                result
            }
        },
    ))

    // {{else}} 分支哨兵，后处理清除裸露残留
    registry.registerMacro("else", MacroDefinitionOptions(
        handler = { MacroEngine.ELSE_MARKER },
    ))
}

// 在嵌套深度 0 的首个 {{else}} 处切分内容；返回 thenBranch to elseBranch（无则 null）
private fun splitOnTopLevelElse(content: String): Pair<String, String?> {
    val items = MacroParser.parseDocument(content).document?.items.orEmpty()
    var depth = 0
    for (item in items) {
        if (item !is MacroItemCall) continue
        val call = item.call
        if (call.variable != null) continue // variableExpr → null
        val endToken = call.endToken ?: continue // 未闭合 → null
        val name = call.name
        if (name.isEmpty()) continue // 无名 → null
        val argCount = call.arguments?.args?.size ?: 0
        val isClosing = call.flags.any { it.text == "/" } // CLOSING_BLOCK
        when {
            name == "if" && !isClosing && argCount == 1 -> depth++
            name == "if" && isClosing -> depth--
            name == "else" && depth == 0 ->
                return content.substring(0, call.startToken.startOffset) to
                    content.substring(endToken.endOffset + 1) // endOffset 含末字符
        }
    }
    return content to null
}

// JS `\s` 全字符类：Java \s 缺 NBSP/BOM/Unicode 空白 → \x{} 补齐（等价 [\t\n\v\f\r    -     　﻿]）
private const val JS_WS = "[\\s\\x{00A0}\\x{FEFF}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}]"

// 取反探测 `/^\s*!/`
private val INVERT_TEST = Regex("^$JS_WS*!")

// 取反剥除 `^\s*!\s*`
private val INVERT_STRIP = Regex("^$JS_WS*!$JS_WS*")

// 变量简写形 `.name` / `$name` 探测
private val VAR_SHORTHAND = Regex("([.$])([a-zA-Z](?:[\\w\\-_]*[\\w])?)")
