package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * lodash `_.merge(target, source)` 的子集（MVU `_.insert`/`_.assign` 的两参对象合并路径用到，
 * `update_variables.ts:1152-1159`）。
 *
 * ## 已复刻的规则（每条都影响可见结果）
 * - 两侧都是普通对象 → 递归合并，键取并集；
 * - 两侧都是数组 → **按下标合并**：`[1,2,3]` 被 `[9]` 合并 → `[9,2,3]`（长数组的尾部**保留**）；
 *   源数组更长时多出的元素**追加**；
 * - 源值是 `undefined` → **跳过**（不覆盖）；`null` → **覆盖**（lodash 只跳 undefined）；
 * - 其余（类型不同、标量、源为标量）→ 源**直接覆盖**。
 *
 * ## 未复刻（M1 记录于方案 §5.9）
 * lodash merge 对 `Date`/`RegExp`/`Map`/`Set`/TypedArray/原型链与 `__proto__` 的防护、以及
 * 自定义 `merge` 对象（`{__lodash_merge__: fn}`）—— 变量文档里不可能出现这些类型，不实现。
 */
internal object JsonMerge {

    fun merge(target: JsonElement, source: JsonElement): JsonElement {
        if (target is JsonObject && source is JsonObject) {
            val result = LinkedHashMap(target)
            for ((key, sourceValue) in source) {
                val existing = result[key]
                result[key] = if (existing == null) sourceValue else merge(existing, sourceValue)
            }
            return JsonObject(result)
        }

        if (target is JsonArray && source is JsonArray) {
            val size = maxOf(target.size, source.size)
            val merged = ArrayList<JsonElement>(size)
            for (index in 0 until size) {
                val sourceValue = source.getOrNull(index)
                val targetValue = target.getOrNull(index)
                merged += when {
                    sourceValue == null -> targetValue!!
                    targetValue == null -> sourceValue
                    else -> merge(targetValue, sourceValue)
                }
            }
            return JsonArray(merged)
        }

        return source
    }

    /**
     * MVU `correctlyMerge`（`util/common.ts:6-9`）：`_.mergeWith(lhs, rhs, (l, r) => isArray(r) ? r : undefined)`
     * = lodash 深合并，唯一定制是**右值为数组时整体替换**（修掉 `_.merge` 的按下标合并尾巴）。
     * `[initvar]` 的书内合并（`variable_init.ts:315`）与开场白块合并（`:166`）用的是它，
     * **不是** [merge]——两者的数组行为正好相反。
     */
    fun mergeReplacingArrays(target: JsonObject, source: JsonObject): JsonObject {
        val result = LinkedHashMap(target)
        for ((key, sourceValue) in source) {
            val existing = result[key]
            result[key] = when {
                existing == null -> sourceValue
                existing is JsonObject && sourceValue is JsonObject -> mergeReplacingArrays(existing, sourceValue)
                else -> sourceValue
            }
        }
        return JsonObject(result)
    }
}