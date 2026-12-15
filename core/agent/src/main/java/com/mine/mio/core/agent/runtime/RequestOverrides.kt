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
    // 软着陆（allowTools=false）仍保留原 tools 声明不变（保护 KV-Cache 且兼容 Claude 历史 tool_use），
    // 改由各协议下发 tool_choice=none / functionCallingConfig.mode=NONE 禁止本步再调工具。
    val base = effectiveTurn.model.chatRequest(
        provider = effectiveTurn.provider,
        messages = outgoing,
        tools = effectiveTurn.toolDefinitions,
        disableToolCalls = !allowTools,
    )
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
