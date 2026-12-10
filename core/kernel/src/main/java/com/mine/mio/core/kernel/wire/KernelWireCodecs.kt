package com.mine.mio.core.kernel.wire

import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.RunOutputOrigin
import com.mine.mio.core.model.TokenUsage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// 内核 wire 辅助编解码收口：OutputReady 载荷（KernelWireOutputCodec）与 LiveStats 统计载荷（KernelWireStatsCodec）。

internal object KernelWireOutputCodec {
    fun encode(event: KernelEvent.OutputReady): JsonObject = buildJsonObject {
        put("runId", event.runId.value)
        put("outputId", event.outputId)
        put("text", event.text)
        put("artifacts", buildJsonArray {
            event.artifacts.forEach { artifact ->
                add(buildJsonObject {
                    put("kind", artifact.kind)
                    put("reference", artifact.reference)
                    put("sourceTool", artifact.sourceTool)
                })
            }
        })
        event.origin?.let { origin ->
            put("origin", buildJsonObject {
                put("consumerId", origin.consumerId)
                put("requestId", origin.requestId)
            })
        }
    }

    fun decode(envelope: WireEnvelope): KernelEvent.OutputReady {
        val p = envelope.payload
        val artifacts = (p["artifacts"] as? JsonArray).orEmpty().map { item ->
            val artifact = item as JsonObject
            RunOutputArtifact(
                KernelWire.str(artifact, "kind"),
                KernelWire.str(artifact, "reference"),
                KernelWire.opt(artifact, "sourceTool").orEmpty(),
            )
        }
        val origin = (p["origin"] as? JsonObject)?.let {
            RunOutputOrigin(KernelWire.str(it, "consumerId"), KernelWire.str(it, "requestId"))
        }
        return KernelEvent.OutputReady(
            envelope.sessionId,
            RunId(KernelWire.opt(p, "runId") ?: checkNotNull(envelope.runId)),
            KernelWire.str(p, "outputId"),
            KernelWire.opt(p, "text").orEmpty(),
            artifacts,
            origin,
        )
    }
}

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
