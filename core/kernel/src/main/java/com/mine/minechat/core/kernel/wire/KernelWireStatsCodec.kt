package com.mine.minechat.core.kernel.wire

import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// 实时统计 wire 编解码（LiveStats 载荷；自 KernelWire 拆出守 300 硬门）：
// usage 三项 + stats 五项全编解码；坏载荷 → null，解码侧回退全零件（容忍，绝不炸）。
internal object KernelWireStatsCodec {

    fun encodeUsage(u: TokenUsage): JsonObject = buildJsonObject {
        put("promptTokens", u.promptTokens)
        put("cachedTokens", u.cachedTokens)
        put("completionTokens", u.completionTokens)
    }

    fun decodeUsage(element: JsonElement?): TokenUsage? =
        element?.jsonObject?.let { o ->
            TokenUsage(
                promptTokens = int(o, "promptTokens"),
                cachedTokens = int(o, "cachedTokens"),
                completionTokens = int(o, "completionTokens"),
            )
        }

    fun encodeStats(s: GenerationStats): JsonObject = buildJsonObject {
        put("requestCount", s.requestCount)
        put("modelTimeMs", s.modelTimeMs)
        put("toolTimeMs", s.toolTimeMs)
        put("ttftSumMs", s.ttftSumMs)
        put("ttftCount", s.ttftCount)
    }

    fun decodeStats(element: JsonElement?): GenerationStats? =
        element?.jsonObject?.let { o ->
            GenerationStats(
                requestCount = int(o, "requestCount"),
                modelTimeMs = long(o, "modelTimeMs"),
                toolTimeMs = long(o, "toolTimeMs"),
                ttftSumMs = long(o, "ttftSumMs"),
                ttftCount = int(o, "ttftCount"),
            )
        }

    private fun int(o: JsonObject, key: String): Int = o[key]!!.jsonPrimitive.content.toInt()

    private fun long(o: JsonObject, key: String): Long = o[key]!!.jsonPrimitive.longOrNull ?: 0L
}
