package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.MacroValueType
import com.mine.minechat.core.domain.prompt.macro.engine.MacroExecutionContext
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs
import com.mine.minechat.core.domain.variable.JsonPath
import com.mine.minechat.core.domain.variable.LodashPath
import com.mine.minechat.core.domain.variable.VariableMacroFormat
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * MVU（酒馆助手）宿主变量宏注册 —— `JS-Slash-Runner src/function/macro_like.ts:96-118`
 * 的 **message 作用域三形态**（M1 范围；`chat/character/preset/global` 四作用域本端无对应
 * 存储，**不注册**——卡片里写了即留原文，失败可见优于假数据）：
 *
 * 1. `{{get_message_variable::路径}}` → 字符串原样，其余 `JSON.stringify`；
 * 2. `{{format_message_variable::路径}}` → 字符串原样，其余 YAML 块风格
 *    （M1 近似，[VariableMacroFormat]），**每个换行补「宏列」个空格**（`macro_like.ts:55`）；
 * 3. `{{format_message_variable_quoted::路径}}` → 同上再 `QUOTE_DOUBLE`（字符串值一律双引号）。
 *
 * 求值链（`macro_like.ts:25-27` 逐行对照）：路径先 `_.unescape`（HTML 实体）→
 * `_.get(包装对象, 路径, null)`（[JsonPath.get]；路径根 = `{stat_data, ...}` **整份**，非
 * stat_data 本身）→ 深度剔除 `$` 前缀键（`omitDeepBy`，`$meta` 等私账不进 prompt）。
 * 无变量链（channel null）≡ JS「该消息无 variables」分支（`variables.ts:70 ?? {}`）：
 * 空包装 ⇒ 一切路径 miss ⇒ 输出 `null`。
 *
 * 与宿主的已知偏差（详记方案 §5.9）：
 *  - 缩进垫片按**根文本列**（`globalOffset`），宿主按「同行先展开的同类宏之后的**已展开**前缀」
 *    递归（`macro_like.ts:37-47`）——前缀里还有未展开宏时列宽有差；
 *  - YAML 发射为 M1 近似（**不做 80 列折行**），逐字节一致列 M2；
 *  - 无 `::` 的裸 `{{get_message_variable}}` 宿主不匹配留原文，本端按空路径 miss 输出 `null`。
 */
internal fun registerMvuVariableMacros(registry: MacroRegistry) {

    // {{get_message_variable::路径}}（macro_like.ts:98-109）
    registry.registerMacro("get_message_variable", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(PATH_ARG)),
        handler = { ctx ->
            val value = resolveValue(ctx)
            if (value is JsonPrimitive && value.isString) value.content
            else VariableMacroFormat.jsonStringify(value ?: JsonNull)
        },
    ))

    // {{format_message_variable::路径}}（macro_like.ts:29-58）
    registry.registerMacro("format_message_variable", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(PATH_ARG)),
        handler = { ctx -> padNewlines(VariableMacroFormat.yamlFormat(resolveValue(ctx) ?: JsonNull, false), ctx) },
    ))

    // {{format_message_variable_quoted::路径}}（macro_like.ts:60-94）
    registry.registerMacro("format_message_variable_quoted", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(PATH_ARG)),
        handler = { ctx -> padNewlines(VariableMacroFormat.yamlFormat(resolveValue(ctx) ?: JsonNull, true), ctx) },
    ))
}

/** 宏名后到 `}}` 的整段 = 路径原文（含 `::` 内嵌等极端形状的保真；缺参容错为整份包装）。 */
private val PATH_ARG = MacroUnnamedArgDef(name = "path", type = listOf(MacroValueType.STRING), optional = true)

/** 求值链：unescape 路径 → `_.get` 包装对象 → 剔 `$` 键。miss / 无链 / **空路径**（lodash `isKey('')` ⇒ 字面量键 `''` ⇒ 必 miss）⇒ null。 */
private fun resolveValue(ctx: MacroExecutionContext): JsonElement? {
    val wrapper: JsonElement = ctx.env.messageVariables ?: JsonObject(emptyMap())
    val path = unescapeHtml(ctx.raw.substringAfter("::", ""))
    if (path.isEmpty()) return null
    val raw = JsonPath.get(wrapper, LodashPath.segments(path))
    return VariableMacroFormat.omitDollarPrefixed(raw ?: return null)
}

/** lodash `_.unescape`：5 个 HTML 实体单趟替换（&amp; 最后解码的二次转义语义同源）。 */
private fun unescapeHtml(text: String): String = HTML_ENTITY.replace(text) { m ->
    when (m.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        else -> "'"
    }
}

/** `^(.*)` 缩进垫片（macro_like.ts:55）：输出中每个换行后补「宏之前那段文本长度」个空格。 */
private fun padNewlines(text: String, ctx: MacroExecutionContext): String {
    val pad = macroColumn(ctx)
    if (pad == 0 || !text.contains('\n')) return text
    return text.replace("\n", "\n" + " ".repeat(pad))
}

/** 宏在根文本（env.content）中的列 = 最近的行首到宏起点的距离（`^(.*)` 的 .length）。 */
private fun macroColumn(ctx: MacroExecutionContext): Int {
    val content = ctx.env.content
    val pos = ctx.globalOffset.coerceIn(0, content.length)
    val lineStart = content.lastIndexOf('\n', maxOf(0, pos - 1)) + 1
    return pos - lineStart
}

private val HTML_ENTITY = Regex("&(amp|lt|gt|quot|#39);")