package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.RequestGateOutcome
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.chatRequest
import kotlinx.serialization.json.buildJsonObject

// 将请求级钩子（request.before）的 Modify 覆盖与异常恢复切模（fallbackModelId）应用到 ChatStreamRequest。
internal suspend fun applyRequestOverrides(
    cur: ResolvedTurn,
    outgoing: List<com.mine.mio.core.model.PromptMessage>,
    gate: RequestGateOutcome,
    fallbackModelId: String?,
    resolveModelById: (suspend (String) -> Pair<ModelInfo, Provider>?)?,
    allowTools: Boolean = true,
): Pair<ResolvedTurn, ChatStreamRequest> {
    val targetModelId = gate.modelIdOverride ?: fallbackModelId
    val effectiveTurn = if (!targetModelId.isNullOrBlank() && targetModelId != cur.model.id && targetModelId != cur.model.wireId) {
        val resolved = resolveModelById?.invoke(targetModelId)
        if (resolved != null) cur.copy(model = resolved.first, provider = resolved.second)
        else cur.copy(model = cur.model.copy(wireId = targetModelId))
    } else cur
    val tools = if (allowTools) effectiveTurn.toolDefinitions else emptyList()
    val base = effectiveTurn.model.chatRequest(effectiveTurn.provider, outgoing, tools)
    if (!gate.hasModifications) return effectiveTurn to base
    val mergedExtraBody = gate.extraBodyPatch?.let { patch ->
        buildJsonObject {
            base.extraBody?.forEach { (k, v) -> put(k, v) }
            patch.forEach { (k, v) -> put(k, v) }
        }
    } ?: base.extraBody
    val mergedHeaders = if (gate.extraHeaders.isEmpty()) base.extraHeaders else base.extraHeaders + gate.extraHeaders
    val patched = base.copy(
        temperature = gate.temperatureOverride ?: base.temperature,
        maxTokens = gate.maxTokensOverride ?: base.maxTokens,
        extraBody = mergedExtraBody,
        extraHeaders = mergedHeaders,
    )
    return effectiveTurn to patched
}
