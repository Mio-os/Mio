package com.mine.mio.core.kernel.wire

import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.RunOutputOrigin
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 完整输出事实的 wire 载荷；可选媒体与归属字段缺席时保持旧载荷可读。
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
        event.origin?.let { origin -> put("origin", buildJsonObject {
            put("consumerId", origin.consumerId)
            put("requestId", origin.requestId)
        }) }
    }

    fun decode(envelope: WireEnvelope): KernelEvent.OutputReady {
        val p = envelope.payload
        val artifacts = (p["artifacts"] as? JsonArray).orEmpty().map { item ->
            val artifact = item as JsonObject
            RunOutputArtifact(KernelWire.str(artifact, "kind"), KernelWire.str(artifact, "reference"),
                KernelWire.opt(artifact, "sourceTool").orEmpty())
        }
        val origin = (p["origin"] as? JsonObject)?.let {
            RunOutputOrigin(KernelWire.str(it, "consumerId"), KernelWire.str(it, "requestId"))
        }
        return KernelEvent.OutputReady(envelope.sessionId,
            RunId(KernelWire.opt(p, "runId") ?: checkNotNull(envelope.runId)),
            KernelWire.str(p, "outputId"), KernelWire.opt(p, "text").orEmpty(), artifacts, origin)
    }
}
