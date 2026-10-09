package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 执行层的共享机制（顶层 `internal`，供 [CommandExecutor] 与 [executeInsert]/[executeDelete] 共用）。
 * 单独成文件是为了守住「单 `.kt` 300 行」硬门，不是为了分层。
 */

/** 单条命令的结局。 */
internal sealed interface CommandOutcome {
    data class Applied(val document: JsonElement) : CommandOutcome

    /** 拒绝原因会进 [VariableEngine.Result.rejections] 并被用户看见，所以必须写成可读中文。 */
    data class Rejected(val reason: String) : CommandOutcome
}

/** 值求值结局（把 [ValueEvaluator] 的两态包成执行层好用的形状）。 */
internal sealed interface ParsedValue {
    data class Ok(val value: JsonElement) : ParsedValue
    data class Bad(val reason: String) : ParsedValue
}

internal fun parseCommandValue(argument: String): ParsedValue = when (val result = ValueEvaluator.evaluate(argument)) {
    is ValueEvaluator.Result.Ok -> ParsedValue.Ok(result.value)
    is ValueEvaluator.Result.Unsupported -> ParsedValue.Bad(result.reason)
}

/** 写回：根路径即整份替换（`_.set('', v)`，`update_variables.ts:979-981`）。 */
internal fun writeAt(document: JsonElement, segments: List<String>, value: JsonElement): CommandOutcome {
    if (segments.isEmpty()) return CommandOutcome.Applied(value)
    return JsonPath.putStrict(document, segments, value)?.let { CommandOutcome.Applied(it) }
        ?: CommandOutcome.Rejected("写入失败：路径 `${segments.joinToString(".")}` 不存在")
}

internal fun putKey(target: JsonObject, key: String, value: JsonElement): JsonObject =
    JsonObject(LinkedHashMap(target).apply { this[key] = value })

/**
 * JS `Number(x)` 的可读子集：数字原样、布尔取 0/1、字符串按数值解析（含空串 → 0）。
 * 解析不了返回 null —— 调用方**必须**据此拒绝（MVU 会得到 `NaN`，序列化时静默变成 `null`）。
 */
internal fun coerceToNumber(value: JsonElement): JsonElement? {
    val primitive = value as? JsonPrimitive
    if (primitive == null) {
        JsonCollections.numberValue(value)?.let { return ValueEvaluator.jsonNumber(it) }
        return null
    }
    if (!primitive.isString) {
        JsonCollections.numberValue(value)?.let { return ValueEvaluator.jsonNumber(it) }
        return when (primitive.content) {
            "true" -> ValueEvaluator.jsonNumber(1.0)
            "false" -> ValueEvaluator.jsonNumber(0.0)
            else -> null
        }
    }
    val text = primitive.content.trim()
    if (text.isEmpty()) return ValueEvaluator.jsonNumber(0.0)
    return text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { ValueEvaluator.jsonNumber(it) }
}

/** JS `String(x)`：数字不能写成 `1.0`（`String(1)` 是 `"1"`），故整数值回退成 `Long` 文本。 */
internal fun jsStringOf(element: JsonElement): String {
    JsonCollections.numberValue(element)?.let { number ->
        val integral = number % 1.0 == 0.0 && number >= -JS_SAFE_INTEGER && number <= JS_SAFE_INTEGER
        return if (integral) number.toLong().toString() else number.toString()
    }
    if (element is JsonPrimitive) return element.content
    return element.toString()
}

/** JS 安全整数界 `2^53 - 1` 的 `Double` 表示。 */
private const val JS_SAFE_INTEGER = 9.007199254740991E15