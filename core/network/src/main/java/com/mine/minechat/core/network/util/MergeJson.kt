package com.mine.minechat.core.network.util

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * 附加请求体片段深度合并（三种 stream format 共用，片段来源见 `ChatStreamRequest.extraBody`）：
 *  - 两侧同为对象的键递归合并（支持 Gemini `generationConfig.thinkingConfig` 这类嵌套片段，不整键覆盖）；
 *  - 标量 / 数组整体覆盖基底键；
 *  - 片段里的 [JsonNull] = 移除该键（「关闭 = 不传此参数」，对齐 temperature null 不进请求体的语义）。
 */
internal fun JsonObject.deepMerge(overlay: JsonObject?): JsonObject {
    if (overlay.isNullOrEmpty()) return this
    val merged = this.toMutableMap()
    overlay.forEach { (key, value) ->
        when {
            value is JsonNull -> merged.remove(key)
            value is JsonObject && merged[key] is JsonObject ->
                merged[key] = (merged[key] as JsonObject).deepMerge(value)
            else -> merged[key] = value
        }
    }
    return JsonObject(merged)
}
