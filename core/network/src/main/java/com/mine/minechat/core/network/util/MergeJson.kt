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

/**
 * **保留键封口**（2026-10-26）：`extraBody` 的来源是用户自由书写的「思考」模板，而三个 format 都是
 * 先把 `model` / `stream` / `stream_options` / `messages` 写死、**最后才合并** `extraBody`
 * ⇒ 用户在模板里写一句 `"stream": false` 就能把请求改成非流式，而解析侧仍按 SSE 读，
 * 结果是整条流静默挂住直到看门狗判死（首字节 120s / 进流 60s），现象伪装成「请求超时」。
 * 故合并前先把这些键从片段里剥掉：模板只能补充参数，不能改写请求骨架。
 *
 * `tools` 不在名单内：它是可选段（无工具时骨架里没有这个键），剥掉反而挡住「模板里加工具」的既有用法；
 * 而 `messages` / `model` / `stream*` 一旦被改写就是协议级损坏。
 */
internal fun JsonObject.withoutReservedKeys(): JsonObject =
    if (keys.none { it in RESERVED_REQUEST_KEYS }) this
    else JsonObject(filterKeys { it !in RESERVED_REQUEST_KEYS })

/** 请求骨架键（`extraBody` 不得覆盖；见 [withoutReservedKeys]）。 */
private val RESERVED_REQUEST_KEYS = setOf("model", "messages", "stream", "stream_options")