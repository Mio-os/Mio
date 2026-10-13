package com.mine.minechat.core.network.util

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * 附加请求体片段深度合并（三种 stream format 共用，片段来源见 `ChatStreamRequest.extraBody`）：
 *  - 两侧同为对象的键递归合并（支持 Gemini `generationConfig.thinkingConfig` 这类嵌套片段，不整键覆盖）；
 *  - 标量 / 数组整体覆盖基底键；
 *  - 片段里的 [JsonNull] = **从请求体摘除该键**（「该键不发送」，对齐 temperature null 不进请求体的语义）。
 *
 * ⚠ **null 摘除是递归的**（2026-10-13 修正）：原实现只在「overlay 当层遍历到的键」上判 null，
 * 嵌套对象里的 null 走 `else` 整块赋值原样发出——Gemini 的「默认」档（`thinkingLevel: null`）
 * 因此会发出一个显式 null 枚举值，照样被 proto-JSON 解析器拒（400）。现在递归进对象内部清理：
 * 嵌套对象先按「null 摘键」自清一遍，清空后若整体为空对象则连该父键一并摘除
 * （`{"thinkingConfig":{}}` 无意义，且 Gemini 对空 thinkingConfig 是否报错未取证，不冒险发）。
 */
internal fun JsonObject.deepMerge(overlay: JsonObject?): JsonObject {
    if (overlay.isNullOrEmpty()) return this
    val merged = this.toMutableMap()
    overlay.forEach { (key, value) ->
        when {
            value is JsonNull -> merged.remove(key)
            value is JsonObject && merged[key] is JsonObject ->
                merged[key] = (merged[key] as JsonObject).deepMerge(value)
            value is JsonObject -> {
                val cleaned = emptyJsonObject().deepMerge(value)
                if (cleaned.isEmpty()) merged.remove(key) else merged[key] = cleaned
            }
            else -> merged[key] = value
        }
    }
    return JsonObject(merged)
}

/** 空对象基底（递归清理的起点；单独提出以免每层重复构造字面量语义）。 */
private fun emptyJsonObject(): JsonObject = JsonObject(emptyMap())