package com.mine.minechat.core.domain.prompt.macro.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 变量仓库：ST variables.js 语义移植；仓库实例挂 MacroEnv.variables 由调用方注入
// 存储值域 String|Double；add/inc/dec 返回 Any?（JSON 数组分支返回 List），归一化交给引擎
interface MacroVariableStore {
    // ST getVariable：缺失 → ''（永不为 null）；数值字符串 → Double
    fun get(name: String): Any?

    // ST setVariable：原样存储（不转数值）
    fun set(name: String, value: Any?)

    // ST exists：键是否存在（不看值）
    fun has(name: String): Boolean

    // ST deleteVariable：删除并返回是否存在过
    fun del(name: String): Boolean

    // ST addVariable：current=get||0；JSON 数组 → push 后返回 List；NaN → 字符串拼接；和为 NaN → 返回 '' 不存储
    fun add(name: String, value: Any?): Any?

    // ST inc（= add(name, 1)）
    fun inc(name: String): Any? = add(name, 1.0)

    // ST dec（= add(name, -1)）
    fun dec(name: String): Any? = add(name, -1.0)
}

// 内存仓库（LinkedHashMap 保插入序；golden harness / 单测用）
class MapVariableStore(initial: Map<String, Any?> = emptyMap()) : MacroVariableStore {
    private val map = LinkedHashMap<String, Any?>(initial)

    // 插入序快照（golden 断言用；值域 String|Double|List）
    internal fun snapshot(): Map<String, Any?> = LinkedHashMap(map)

    override fun get(name: String): Any? {
        val v = map[name] ?: return ""
        if (v is String) {
            // (v?.trim?.()==='' || isNaN(Number(v))) ? (v||'') : Number(v)
            if (v.trim().isEmpty()) return v
            val num = MacroCoercion.jsToNumber(v)
            return if (num.isNaN()) v else num
        }
        return v
    }

    override fun set(name: String, value: Any?) {
        map[name] = value
    }

    override fun has(name: String): Boolean = map.containsKey(name)

    override fun del(name: String): Boolean = map.remove(name) != null

    override fun add(name: String, value: Any?): Any? {
        // currentValue = getVariable(name) || 0（JS falsy：''/0 → 0）
        val got = get(name)
        val current: Any = if (MacroCoercion.jsTruthy(got)) got!! else 0.0
        if (current is String) {
            val array = tryParseJsonArray(current)
            if (array != null) {
                val pushed = array + listOf(value)
                set(name, MacroCoercion.jsonStringify(pushed))
                return pushed // ST 返回数组本身（normalize → JSON.stringify）
            }
        }
        val increment = MacroCoercion.jsToNumberOf(value)
        if (increment.isNaN() || MacroCoercion.jsToNumberOf(current).isNaN()) {
            // stringValue = `${currentValue || ''}${value}`（Double 经 jsToString 插值）
            val stringValue = MacroCoercion.jsStringOf(if (MacroCoercion.jsTruthy(current)) current else "") +
                MacroCoercion.jsStringOf(value)
            set(name, stringValue)
            return stringValue
        }
        val newValue = MacroCoercion.jsToNumberOf(current) + increment
        if (newValue.isNaN()) return "" // 不存储
        set(name, newValue)
        return newValue
    }

    // ST：JSON.parse 成功且为数组 → 数组分支；否则 null（普通分支）
    private fun tryParseJsonArray(text: String): List<Any?>? = try {
        val element = Json.parseToJsonElement(text)
        if (element is JsonArray) element.map { jsonToValue(it) } else null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun jsonToValue(element: kotlinx.serialization.json.JsonElement): Any? = when (element) {
        is JsonArray -> element.map { jsonToValue(it) }
        is JsonObject -> element.mapValues { jsonToValue(it.value) }
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.content == "null" -> null
            element.content == "true" -> true
            element.content == "false" -> false
            else -> MacroCoercion.jsToNumber(element.content) // JSON 数值 → Double（再序列化经 jsToString）
        }
    }
}
