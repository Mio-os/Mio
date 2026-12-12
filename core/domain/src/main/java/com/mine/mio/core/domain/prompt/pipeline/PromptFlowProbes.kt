package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPorts

/**
 * 中央上下文总线（Central Context Bus）左侧数据源探针（与 Rust `runner/flow_probes.rs` 1:1 对齐）：
 * 在组装提示词时把预设/角色卡、历史链、长期记忆、技能目录与活跃工具声明以独立端口脉冲注入 `prompt`。
 */
internal object PromptFlowProbes {

    fun emitContextSources(
        flowHub: FlowTelemetryHub,
        sessionId: String?,
        parentSessionId: String?,
        runId: String?,
        card: PipelineCard,
        preset: TavernPreset,
        history: List<PipelineHistoryMessage>,
        extraMacros: Map<String, String>,
        toolNames: Set<String>,
    ) {
        // 1. 预设与角色卡（storage:preset -> prompt:bus.preset）
        var presetChars = (
            card.name.length +
                card.description.length +
                card.personality.length +
                card.scenario.length +
                card.firstMes.length +
                card.mesExample.length
            ).toLong()
        var presetEntries = 0L
        for (entry in preset.entries) {
            if (entry.mounted && entry.enabled && !entry.marker) {
                presetEntries++
                presetChars += entry.content.length.toLong()
            }
        }
        val presetName = preset.name.trim().ifEmpty { "默认预设" }
        if (presetChars > 0L || presetEntries > 0L) {
            flowHub.emitInstant(
                from = FlowModules.STORAGE,
                to = FlowModules.PROMPT,
                label = "挂载预设 · $presetName",
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                fromPort = FlowPorts.STORAGE_PRESET,
                toPort = FlowPorts.BUS_PRESET,
                subTarget = "context.preset",
                bytes = presetChars,
                count = presetEntries.coerceAtLeast(1L),
                detail = { presetName },
            )
        }

        // 2. 会话历史链（storage:history -> prompt:bus.history）
        if (history.isNotEmpty()) {
            val histChars = history.sumOf { it.content.length.toLong() }
            val histCount = history.size.toLong()
            flowHub.emitInstant(
                from = FlowModules.STORAGE,
                to = FlowModules.PROMPT,
                label = "加载历史 · $histCount 条",
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                fromPort = FlowPorts.STORAGE_HISTORY,
                toPort = FlowPorts.BUS_HISTORY,
                subTarget = "context.history",
                bytes = histChars,
                count = histCount,
            )
        }

        // 3. 长期记忆召回（memory:recall -> prompt:bus.memory）
        var memChars = 0L
        var memCount = 0L
        for ((k, v) in extraMacros) {
            if (k.contains("memory", ignoreCase = true) && v.isNotBlank()) {
                memChars += v.length.toLong()
                memCount++
            }
        }
        if (memChars > 0L) {
            flowHub.emitInstant(
                from = FlowModules.MEMORY,
                to = FlowModules.PROMPT,
                label = "长期记忆召回注入",
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                fromPort = FlowPorts.MEMORY_RECALL,
                toPort = FlowPorts.BUS_MEMORY,
                subTarget = "context.memory",
                bytes = memChars,
                count = memCount.takeIf { it > 0L },
            )
        }

        // 4. 技能目录（storage:skills -> prompt:bus.skills）
        val skillChars = extraMacros.entries
            .filter { (k, v) -> k.contains("skill", ignoreCase = true) && v.isNotBlank() }
            .sumOf { it.value.length.toLong() }
        if (skillChars > 0L) {
            flowHub.emitInstant(
                from = FlowModules.STORAGE,
                to = FlowModules.PROMPT,
                label = "挂载技能目录",
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                fromPort = FlowPorts.STORAGE_SKILLS,
                toPort = FlowPorts.BUS_SKILLS,
                subTarget = "context.skills",
                bytes = skillChars,
            )
        }

        // 5. 活跃工具声明表（tools:catalog -> prompt:bus.tools）
        if (toolNames.isNotEmpty()) {
            val toolCount = toolNames.size.toLong()
            val nameBytes = toolNames.sumOf { it.length.toLong() }
            flowHub.emitInstant(
                from = FlowModules.TOOLS,
                to = FlowModules.PROMPT,
                label = "挂载 $toolCount 项工具声明",
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                fromPort = FlowPorts.TOOLS_CATALOG,
                toPort = FlowPorts.BUS_TOOLS,
                subTarget = "context.tools",
                bytes = nameBytes,
                count = toolCount,
            )
        }
    }
}
