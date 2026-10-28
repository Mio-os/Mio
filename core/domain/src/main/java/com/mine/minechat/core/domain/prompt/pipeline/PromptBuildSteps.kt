package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver

/**
 * 组装管线的低级步骤（[PromptBuilder.build] 与 [PromptSimpleRoute.build] 共用）——自 PromptBuilder.kt
 * 拆出守 300 行硬上限（2026-09-23 注入入口分叉）：
 *
 *  1. [macroContextOf] = build 步骤 3 宏上下文；
 *  2. [cfOf] = 步骤 4 卡字段过宏（CF）；
 *  3. [buildHist] / [wrap] = 步骤 5 聊天历史构造（nz → from_card 空落开场白 → strip 非空保留 → historyWrap）。
 *
 * ⭐ **两条路线共用同一份实现是刻意的**：宏接线只准有一处，否则预设路线与简单路线会各自漂移
 * （分叉时定的规矩；抽取后 golden 9 用例逐字节零漂移 = 共用未改语义的证明）。
 */

/** 消息角色（管线内部字面量；不是 ST 角色枚举，也不做本地化）。 */
internal const val ROLE_SYSTEM = "system"
internal const val ROLE_USER = "user"
internal const val ROLE_ASSISTANT = "assistant"

/**
 * 历史行（对照 HIST 单项：raw = nz 后原文供激活扫描，content = 包装后进消息）。
 *
 * [segments] = **原生 wire 段**（2026-10-28 结构化历史）：非空时请求体按段回放，
 * 预设展开/正则/宏都不许改写它；空 = 旧行为（单条 `role + content`）。
 */
internal data class HistLine(
    val role: String,
    val raw: String,
    val content: String,
    val segments: List<HistorySegment> = emptyList(),
)

/** 宏上下文（build 步骤 3）：{{user}}/{{persona}} 取配置，其余取覆盖后的卡字段原文（不过 nz/宏）。 */
internal fun macroContextOf(d: PipelineCard, config: PipelineConfig) = MacroContext(
    user = config.userName, char = d.name,
    description = d.description, personality = d.personality,
    scenario = d.scenario, persona = config.persona, mesExamplesRaw = d.mesExample,
    charPrompt = d.systemPrompt, charInstruction = d.postHistoryInstructions,
    creatorNotes = d.creatorNotes, charVersion = d.characterVersion,
    model = config.model,
    // 记忆六宏取值源（assemble() 的 suspend 侧已查库算好，此处只透传；缺省 EMPTY = 全空）
    memoryPools = config.memoryPools,
)

/** 卡字段各自过一遍宏（build 步骤 4；baseChatReplace：nz 后 strip 非空才 apply）。 */
internal fun cfOf(d: PipelineCard, eng: TavernMacroResolver): Map<String, String> =
    CF_KEYS.associateWith { k ->
        val v = nz(d.field(k) ?: "")
        if (v.isNotBlank()) eng.apply(v) ?: v else v
    }

/**
 * 对照 HIST 构造：nz → from_card 空 assistant 消息回落开场白 → strip 非空保留 → wrap。
 *
 * ⚠ **带 [PipelineHistoryMessage.segments] 的行不套 [wrap]**（2026-10-28）：包装规则是给「一段纯文本」
 * 套壳的，而结构化段是原生的 tool_use / tool_result 配对，套壳会直接破坏协议合法性。
 * 这类行照旧进 HIST（宏/激活扫描要它们的正文），但 wire 侧按段原样回放。
 */
internal fun buildHist(
    history: List<PipelineHistoryMessage>,
    firstMes: String,
    wrapRules: Map<String, String>,
): List<HistLine> {
    val out = mutableListOf<HistLine>()
    for (m in history) {
        var content = nz(m.content)
        if (content.isBlank() && m.fromCard && m.role == ROLE_ASSISTANT) content = firstMes
        // 结构化行：正文可为空也算在手（工具段自带内容），且不再套 wrap
        if (content.isNotBlank() || m.segments.isNotEmpty()) {
            val wrapped = if (m.segments.isNotEmpty()) content else wrap(m.role, content, wrapRules)
            out += HistLine(m.role, content, wrapped, m.segments)
        }
    }
    return out
}

/** 对照 wrap()：模板存在且非空 → 替换 {content}（全量替换）；否则原样。 */
internal fun wrap(role: String, s: String, rules: Map<String, String>): String {
    val tpl = rules[role]
    return if (!tpl.isNullOrEmpty()) tpl.replace("{content}", s) else s
}