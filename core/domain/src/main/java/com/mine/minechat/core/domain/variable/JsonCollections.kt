package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 变量文档的集合原语：JS `Array.prototype.splice` 的插入/删除、lodash `_.isEqual` 的近似、
 * 以及 VWD（`[值, 描述]`）判定。
 *
 * ## 与 JS 的两处刻意差异
 * 1. `splice` 的**负下标/越界**按 JS 语义归一（见 [spliceInsert]），但 [spliceRemove] 走的是 MVU
 *    delete 分支那条**严格**口径（`0 <= i < length` 才删），两条本来就是两套规则，不合并；
 * 2. `_.isEqual` 在 JS 里 `1 === 1.0` 成立，而本端 `JsonPrimitive(1L) != JsonPrimitive(1.0)`
 *    ⇒ [jsonEquals] 对「两侧都是数字」先按数值比（见其 KDoc）。
 */
internal object JsonCollections {

    /** JS `arr.splice(start, 0, value)`：`start` 按 JS 归一（负数从尾部数、越界夹到两端）。 */
    fun spliceInsert(array: JsonArray, rawIndex: Int, value: JsonElement): JsonArray {
        val size = array.size
        val start = (if (rawIndex < 0) size + rawIndex else rawIndex).coerceIn(0, size)
        val list = array.toMutableList()
        list.add(start, value)
        return JsonArray(list)
    }

    /** MVU delete 的数组口径（`update_variables.ts:1448-1459`）：**越界与负下标一律不删**（返回 null）。 */
    fun spliceRemove(array: JsonArray, index: Int): JsonArray? {
        if (index < 0 || index >= array.size) return null
        return JsonArray(array.toMutableList().apply { removeAt(index) })
    }

    /**
     * JS `arr["3"] = v`（**字符串**下标原地覆盖，不位移）：下标在界内替换，越界则补 `null` 到该位再写。
     * 补 `null` 不是偷懒 —— JS 越界赋值造的是空洞，而 `JSON.stringify([1,2,,,9])` 输出正是
     * `[1,2,null,null,9]`（洞序列化成 null）。
     */
    fun setArrayIndex(array: JsonArray, index: Int, value: JsonElement): JsonArray {
        val list = array.toMutableList()
        while (list.size <= index) list.add(JsonNull)
        list[index] = value
        return JsonArray(list)
    }

    /**
     * 近似 `_.isEqual`。
     * ⚠ 数字：JS 只有一种数字类型，`_.isEqual(1, 1.0) === true`；本端 `Long`/`Double` 是两个
     * `JsonPrimitive` ⇒ 两侧都是数字时按 `Double` 数值比，其余交给结构相等（`JsonElement` 的 `equals`）。
     */
    fun jsonEquals(left: JsonElement, right: JsonElement): Boolean {
        val leftNumber = numberValue(left)
        val rightNumber = numberValue(right)
        if (leftNumber != null && rightNumber != null) return leftNumber == rightNumber
        return left == right
    }

    /** 是「非字符串的原语」就给出它的 `Double`，否则 null（`true`/`"1"` 都不算数字，同 JS 的 `typeof`）。 */
    fun numberValue(element: JsonElement): Double? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.content.toDoubleOrNull()
    }

    /**
     * VWD 判定 —— **逐字对齐** `variable_def.ts:59-61` 的
     * `Array.isArray(v) && v.length === 2 && typeof v[1] === 'string'`。
     * 注意 `[1]` 必须是字符串：`[3, 4]` 不是 VWD（是普通二元数组）。
     */
    fun asValueWithDescription(value: JsonElement?): JsonArray? {
        val array = value as? JsonArray ?: return null
        if (array.size != 2) return null
        val description = array[1] as? JsonPrimitive ?: return null
        return if (description.isString) array else null
    }

    /**
     * MVU `_.add` 的 VWD 判定（`update_variables.ts:1510-1511`）**比上面更严**：
     * 额外要求 `typeof oldValue[0] !== 'object'`（JS 里 `typeof null === 'object'` ⇒ `[null,'描述']` 不算）。
     * 这条差异是源码事实，不是我加的。
     */
    fun asAddableValueWithDescription(value: JsonElement?): JsonArray? {
        val array = asValueWithDescription(value) ?: return null
        val head = array[0]
        return if (head is JsonObject || head is JsonArray) null else array
    }
}