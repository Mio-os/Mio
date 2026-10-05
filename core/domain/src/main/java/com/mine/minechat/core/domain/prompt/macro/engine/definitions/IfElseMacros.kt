package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEngine
import com.mine.minechat.core.domain.prompt.macro.engine.MacroItemCall
import com.mine.minechat.core.domain.prompt.macro.engine.MacroParser
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

/**
 * {{if}}/{{else}} —— ST core-macros.js :96-225 移植（方案 §3；Gate E2 的 {{if}} 七套件主消费面）。
 *
 * handler 顺序逐字节对照 ST :159-212：
 * 1. 前导 `!`（JS \s 全类）→ inverted，剥 `^\s*!\s*`；
 * 2. resolve(condition)（延迟参数 → 此处才求值嵌套宏）；
 * 3. **解析后**的文本若仍形如 `.name`/`$name` → 经 {{getvar}}/{{getglobalvar}} 取值
 *    （裸简写在第 2 步已被 Walker 变量表达式求值，此分支只命中「值本身是简写形」的链式场景 —— ST 原序保真）；
 * 4. 否则若是已注册宏名（getPrimaryMacro 且 minArgs===0）→ resolve({{name}}) 自动展开；
 * 5. falsy = `''` 或 isFalseBoolean（off/false/0）；inverted 翻转；
 * 6. splitOnTopLevelElse 切分原文，仅 resolve 选中分支（else 缺失且 falsy → ''）；
 * 7. 无 `#` 标志 → trimContent（引擎 scoped 自动缩进 trim）。
 *
 * getPrimaryMacro 查**注册时注入的同一 registry 实例**（ST 为全局单例，语义等价）。
 */
internal fun registerIfElseMacros(registry: MacroRegistry) {

    registry.registerMacro("if", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = "condition"),
            MacroUnnamedArgDef(name = "content"),
        )),
        // 嵌套宏只在选中分支求值 → 延迟参数解析（ST :157-158）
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

    // {{else}} -> if 块内分支哨兵（后处理 cleanup-else-marker 清除裸露残留）
    registry.registerMacro("else", MacroDefinitionOptions(
        handler = { MacroEngine.ELSE_MARKER },
    ))
}

/**
 * ST splitOnTopLevelElse（core-macros.js :104-128）：在嵌套深度 0 的首个 {{else}} 处切分。
 * 顶层宏节点经 extractMacroInfo（MacroCstWalker.js :162-201）投影：变量表达式 / 未闭合 /
 * 无名 → null 跳过；名称为**原始大小写** image（`=== 'if'` 大小写敏感，ST 原样）；
 * 仅 1 参非闭合 {{if}} 计入深度（内联 {{if::c::t}} 不影响），{{/if}} 出栈。
 * @return thenBranch to elseBranch（无顶层 else → content to null）
 */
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

/** ST `/^\s*!/`（取反探测）。 */
private val INVERT_TEST = Regex("^$JS_WS*!")

/** ST 正则 `^\s*!\s*`（带 / 定界；replace 无 g → 首个匹配，^ 锚定即唯一）。 */
private val INVERT_STRIP = Regex("^$JS_WS*!$JS_WS*")

/** ST `^([.$])(MACRO_VARIABLE_SHORTHAND_PATTERN)$`；MacroLexer.js :26 = `[a-zA-Z](?:[\w\-_]*[\w])?`（matchEntire ≡ 全锚定）。 */
private val VAR_SHORTHAND = Regex("([.$])([a-zA-Z](?:[\\w\\-_]*[\\w])?)")
