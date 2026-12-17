package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.prompt.pipeline.HistorySegment
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptVideo

// 预设展开器：把挂载条目 + 聊天历史 + 预设自定深度注入展成消息序列 + 中文轨迹。
// chatHistory 是唯一结构性占位槽；带 injectionPosition == 1 且设置 injectionDepth 的普通条目按深度插入聊天历史中。
object PresetExpander {

    const val SKIP_DISABLED = "跳过·预设未启用"
    const val SKIP_EMPTY = "跳过·空内容"
    const val SLOT_CHAT_HISTORY = "chatHistory"
    const val INJECTION_IN_CHAT = 1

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

    data class PresetTrace(val idx: Int, val identifier: String, val result: String)

    data class ExpansionResult(val msgs: List<PresetMsg>, val trace: List<PresetTrace>)

    data class ChatHistoryLine(
        val role: String,
        val content: String,
        val segments: List<HistorySegment> = emptyList(),
        val reasoning: String = "",
        val thinkingSignatures: List<String> = emptyList(),
        val images: List<PromptImage> = emptyList(),
        val videos: List<PromptVideo> = emptyList(),
    )

    // entries = 挂载条目按 entryIndex 升序；onlyEnabled 时禁用条目记轨迹跳过。
    fun expand(
        entries: List<PresetEntry>,
        history: List<ChatHistoryLine>,
        onlyEnabled: Boolean = true,
    ): ExpansionResult {
        val msgs = mutableListOf<PresetMsg>()
        val trace = mutableListOf<PresetTrace>()
        val depthInjections = entries.filter { e ->
            (!onlyEnabled || e.enabled) &&
                !e.marker &&
                e.identifier != SLOT_CHAT_HISTORY &&
                e.injectionPosition == INJECTION_IN_CHAT &&
                e.injectionDepth != null &&
                e.content.isNotBlank()
        }.sortedWith(compareBy<PresetEntry> { it.injectionOrder ?: Int.MAX_VALUE }.thenBy { it.entryIndex })
        val depthIds = depthInjections.mapTo(HashSet()) { it.identifier }
        var historyInjected = false

        for (e in entries) {
            if (onlyEnabled && !e.enabled) {
                trace += PresetTrace(e.entryIndex, e.identifier, SKIP_DISABLED)
                continue
            }
            if (e.identifier == SLOT_CHAT_HISTORY) {
                injectHistory(e, history, depthInjections, msgs, trace, isFallback = false)
                historyInjected = true
                continue
            }
            if (e.identifier in depthIds) {
                continue
            }
            if (e.marker || e.content.isBlank()) {
                trace += PresetTrace(e.entryIndex, e.identifier, SKIP_EMPTY)
                continue
            }
            msgs += PresetMsg(e.role, e.content, e.identifier)
            trace += PresetTrace(e.entryIndex, e.identifier, "OK role=${e.role} ${e.content.length}字符")
        }
        // 兜底防丢：若预设缺失、未挂载或停用了 chatHistory 占位槽且历史非空，末尾自动补注历史，绝不静默丢弃用户消息。
        if (!historyInjected && history.isNotEmpty()) {
            val fallbackSlot = PresetEntry(
                entryIndex = entries.size,
                identifier = SLOT_CHAT_HISTORY,
                name = "Chat History",
                enabled = true,
                role = "system",
                content = "",
                systemPrompt = true,
                marker = true,
                mounted = true,
            )
            injectHistory(fallbackSlot, history, depthInjections, msgs, trace, isFallback = true)
        }
        return ExpansionResult(msgs, trace)
    }

    private fun injectHistory(
        e: PresetEntry,
        history: List<ChatHistoryLine>,
        depthEntries: List<PresetEntry>,
        msgs: MutableList<PresetMsg>,
        trace: MutableList<PresetTrace>,
        isFallback: Boolean,
    ) {
        val at = HashMap<Int, MutableList<PresetEntry>>()
        for (d in depthEntries) {
            val depth = (d.injectionDepth ?: 0).coerceAtLeast(0)
            val pos = (history.size - depth).coerceIn(0, history.size)
            at.getOrPut(pos) { mutableListOf() }.add(d)
        }
        val verb = if (isFallback) "兜底展开" else "展开"
        for (k in 0..history.size) {
            for (d in at[k].orEmpty()) {
                val depth = (d.injectionDepth ?: 0).coerceAtLeast(0)
                msgs += PresetMsg(d.role, d.content, "${d.identifier}·d$depth")
                trace += PresetTrace(d.entryIndex, d.identifier, "深度注入 d$depth@$k ${d.content.length}字符")
            }
            if (k < history.size) {
                val h = history[k]
                msgs += PresetMsg(
                    h.role, h.content, "chatHistory·${h.role}",
                    h.segments, h.reasoning, h.thinkingSignatures, h.images, h.videos,
                )
                trace += PresetTrace(e.entryIndex, e.identifier, "$verb·${h.role} ${h.content.length}字符")
            }
        }
    }
}
