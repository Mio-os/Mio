package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.domain.prompt.pipeline.HistorySegment
import com.mine.mio.core.domain.prompt.worldbook.DepthGroup
import com.mine.mio.core.model.PresetEntry

// 预设展开器：把挂载条目 + 槽位内容 + 聊天历史 + 深度分组展成消息序列 + 中文轨迹。
// 语义对照 st_pipeline/assembler.py 展开循环；marker 条目取槽位内容，chatHistory 按深度注入。
object PresetExpander {

    const val SKIP_DISABLED = "跳过·预设未启用"
    const val SKIP_SLOT_EMPTY = "跳过·槽位空"
    const val SKIP_EMPTY = "跳过·空内容"
    const val SLOT_CHAT_HISTORY = "chatHistory"

    // 展开产物消息（squash 前形态；segments = 原生 wire 段，不许改写）。
    // reasoning/thinkingSignatures = 思考回传载荷（透传，见 pipeline.PipelineHistoryMessage）。
    data class PresetMsg(
        val role: String,
        val content: String,
        val slot: String,
        val segments: List<HistorySegment> = emptyList(),
        val reasoning: String = "",
        val thinkingSignatures: List<String> = emptyList(),
        val images: List<PromptImage> = emptyList(),
        val videos: List<PromptVideo> = emptyList(),
    )

    // 轨迹单行（展开轨迹的 {idx, id, 结果}）。
    data class PresetTrace(val idx: Int, val identifier: String, val result: String)

    data class ExpansionResult(val msgs: List<PresetMsg>, val trace: List<PresetTrace>)

    // 包装后的历史行；segments = 原生 wire 段：展开器只决定它摆在哪，绝不读写它。
    data class ChatHistoryLine(
        val role: String,
        val content: String,
        val segments: List<HistorySegment> = emptyList(),
        val reasoning: String = "",
        val thinkingSignatures: List<String> = emptyList(),
        val images: List<PromptImage> = emptyList(),
        val videos: List<PromptVideo> = emptyList(),
    )

    // entries = 挂载条目按 entryIndex 升序；slots = 预计算槽位表；onlyEnabled 时禁用条目记轨迹跳过。
    fun expand(
        entries: List<PresetEntry>,
        slots: Map<String, String>,
        history: List<ChatHistoryLine>,
        depthGroups: List<DepthGroup> = emptyList(),
        onlyEnabled: Boolean = true,
    ): ExpansionResult {
        val msgs = mutableListOf<PresetMsg>()
        val trace = mutableListOf<PresetTrace>()
        for (e in entries) {
            if (onlyEnabled && !e.enabled) {
                trace += PresetTrace(e.entryIndex, e.identifier, SKIP_DISABLED)
                continue
            }
            if (e.identifier == SLOT_CHAT_HISTORY) {
                injectDepth(e, history, depthGroups, msgs, trace)
                continue
            }
            val inSlot = e.marker && slots.containsKey(e.identifier)
            val content = if (inSlot) slots.getValue(e.identifier) else e.content
            if (inSlot && content.isBlank()) {
                trace += PresetTrace(e.entryIndex, e.identifier, SKIP_SLOT_EMPTY)
                continue
            }
            if (content.isBlank()) {
                trace += PresetTrace(e.entryIndex, e.identifier, SKIP_EMPTY)
                continue
            }
            msgs += PresetMsg(e.role, content, e.identifier)
            trace += PresetTrace(
                e.entryIndex, e.identifier, "OK role=${e.role} ${content.length}字符")
        }
        return ExpansionResult(msgs, trace)
    }

    // chatHistory 分支：k 从 0 到 history.size，先吐落在 k 的深度组、再吐第 k 条历史。
    private fun injectDepth(
        e: PresetEntry,
        history: List<ChatHistoryLine>,
        depthGroups: List<DepthGroup>,
        msgs: MutableList<PresetMsg>,
        trace: MutableList<PresetTrace>,
    ) {
        val at = HashMap<Int, MutableList<DepthGroup>>()
        for (g in depthGroups) {
            val pos = maxOf(0, minOf(history.size, history.size - g.depth))
            at.getOrPut(pos) { mutableListOf() }.add(g)
        }
        for (k in 0..history.size) {
            for (g in at[k].orEmpty()) {
                val role = when (g.role) {
                    2 -> "assistant"
                    1 -> "user"
                    else -> "system"
                }
                msgs += PresetMsg(role, g.content, "WIDepth·d${g.depth}")
                trace += PresetTrace(
                    e.entryIndex, e.identifier,
                    "深度注入 d${g.depth}@$k ${g.content.length}字符")
            }
            if (k < history.size) {
                val h = history[k]
                // 结构化行原样带 segments 过展开器（预设不感知、不改写；见 [ChatHistoryLine]）
                msgs += PresetMsg(h.role, h.content, "chatHistory·${h.role}", h.segments, h.reasoning, h.thinkingSignatures, h.images, h.videos)
                trace += PresetTrace(
                    e.entryIndex, e.identifier, "展开·${h.role} ${h.content.length}字符")
            }
        }
    }
}