package com.mine.mio.core.tools

import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// JVM 工具统一脏入参解析原语（对齐 Rust `opt_positive_usize` 与全局防呆守则 #3）：
// 1. 省略 / 显式 JsonNull / 空串 "" / <=0 均按缺省处理，绝不把 0 误夹为 1；
// 2. 未知幻觉参数显式拒收并返回合法参数清单。
internal object ToolArgGuards {

    fun rejectUnknownKeys(
        arguments: JsonObject,
        allowed: Set<String>,
        toolName: String,
    ): ToolResultContent? {
        val unknown = arguments.keys.filter { it !in allowed }.sorted()
        if (unknown.isEmpty()) return null
        return ToolResultContent(
            "❌ 工具 $toolName 收到未声明的参数：${unknown.joinToString(", ")}。合法参数为：${allowed.sorted().joinToString(", ")}。",
            isError = true,
        )
    }

    fun optPositiveIntOrNull(arguments: JsonObject, key: String, max: Int): Int? {
        val elem = arguments[key] ?: return null
        if (elem is JsonNull) return null
        val prim = elem as? JsonPrimitive ?: return null
        val v = prim.intOrNull ?: return null
        if (v <= 0) return null
        return v.coerceAtMost(max)
    }

    fun optPositiveInt(arguments: JsonObject, key: String, default: Int, max: Int): Int =
        optPositiveIntOrNull(arguments, key, max) ?: default.coerceIn(1, max)

    fun optNonNegativeInt(arguments: JsonObject, key: String, default: Int = 0): Int {
        val elem = arguments[key] ?: return default
        if (elem is JsonNull) return default
        val prim = elem as? JsonPrimitive ?: return default
        val v = prim.intOrNull ?: return default
        return v.coerceAtLeast(0)
    }
}
