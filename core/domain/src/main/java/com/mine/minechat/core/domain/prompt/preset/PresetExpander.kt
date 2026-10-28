package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.pipeline.HistorySegment
import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import com.mine.minechat.core.model.PresetEntry

/**
 * 预设展开器：把「挂载条目 + 槽位内容 + 聊天历史 + @深度分组」展成消息序列 + 中文轨迹。
 *
 * 权威语义 = st_pipeline/assembler.py L193-226（展开循环），逐字节复刻：
 *  - 闸门顺序：预设未启用 → chatHistory 深度注入分支 → marker 槽位取值 → 槽位空 → 空内容 → OK；
 *  - `仓库无此条`（Python L197-199）在 Kotlin 侧不可达：StPresetMapper 导入时已丢弃
 *    repo-miss 顺序项（entryIndex 保留原位次，运行时效果与 Python 一致 = 什么都不展开）；
 *  - chatHistory 不看 marker（Python 只按 identifier 分支）；
 *  - marker=true 且 identifier 在 [slots] 中 → 取槽位内容，否则取条目自有 content
 *    （jailbreak 槽位仅当角色卡 post_history_instructions 非空才进 slots →
 *    缺键时 marker 条目回落到预设自带越狱词，对齐 Python `i in SLOT` 判断）；
 *  - 深度注入位置 = clamp(history.size - depth, 0, history.size)，组内保持
 *    [DepthGroup] 传入顺序（对齐 Python at.setdefault(pos).append）；
 *  - role 映射：2→assistant、1→user、其余→system；slot 标签 `WIDepth·d{depth}`、
 *    `chatHistory·{role}`；轨迹 `深度注入 d{depth}@{k} {n}字符`、`展开·{role} {n}字符`。
 *
 * 已知偏差（PresetMapperBehaviorTest 锁定）：ST 仓库条目缺 role 键时 Python 轨迹打印
 * `OK role=None`（消息 role 仍取默认 system）；Kotlin 的 [PresetEntry.role] 非空
 * 默认 "system" → 轨迹打印 `OK role=system`。真实 ST 导出恒带 role，不影响产物消息。
 */
object PresetExpander {

    const val SKIP_DISABLED = "跳过·预设未启用"
    const val SKIP_SLOT_EMPTY = "跳过·槽位空"
    const val SKIP_EMPTY = "跳过·空内容"
    const val SLOT_CHAT_HISTORY = "chatHistory"

    /** 展开产物消息（对应 assembler.py msgs 单项 {role, content, slot}，squash 前形态；[segments] 见 [ChatHistoryLine]）。 */
    data class PresetMsg(
        val role: String,
        val content: String,
        val slot: String,
        val segments: List<HistorySegment> = emptyList(),
    )

    /** 轨迹单行（对应 report['预设']['展开轨迹'] 的 {idx, id, 结果}）。 */
    data class PresetTrace(val idx: Int, val identifier: String, val result: String)

    data class ExpansionResult(val msgs: List<PresetMsg>, val trace: List<PresetTrace>)

    /**
     * 包装后的历史行（content = wrap 后文本；slot 后缀用 role，对齐 Python HIST 项）。
     *
     * [segments] = **原生 wire 段**（2026-10-28 结构化历史）：非空时该行带着 tool_use/tool_result 配对
     * 或思考签名走完全程。预设展开**只决定它摆在哪**（chatHistory 槽位按深度分组切位），
     * 绝不读写它——这就是「预设只是注入框架、原生工具请求一律不动」在展开器里的落点。
     */
    data class ChatHistoryLine(
        val role: String,
        val content: String,
        val segments: List<HistorySegment> = emptyList(),
    )

    /**
     * @param entries 挂载条目（mounted=true），须按 entryIndex 升序传入（= prompt_order 位次）。
     * @param slots 预计算槽位表（阶段 F 由角色卡 CF 字段 + 世界书 BEFORE/AFTER 填入；
     *   personaDescription = persona_format 包装的用户设定（设定空则空槽）；main 恒在；jailbreak 仅覆盖时在）。
     * @param onlyEnabled 对齐 cfg PRESET.only_enabled：true 时 disabled 条目记轨迹跳过。
     */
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

    /** chatHistory 分支：k 从 0 到 history.size，先吐落在 k 的深度组、再吐第 k 条历史。 */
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
                msgs += PresetMsg(h.role, h.content, "chatHistory·${h.role}", h.segments)
                trace += PresetTrace(
                    e.entryIndex, e.identifier, "展开·${h.role} ${h.content.length}字符")
            }
        }
    }
}
