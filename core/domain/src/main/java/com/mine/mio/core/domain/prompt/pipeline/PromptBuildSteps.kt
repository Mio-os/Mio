package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.prompt.macro.TavernMacroResolver
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptVideo

// 组装管线的低级步骤（PromptBuilder.build 与 PromptSimpleRoute.build 共用）。
// 两条路线共用同一份宏接线实现是刻意的，防止各自漂移。

// 消息角色（管线内部字面量；不是 ST 角色枚举，也不做本地化）。
internal const val ROLE_SYSTEM = "system"
internal const val ROLE_DEVELOPER = "developer"
internal const val ROLE_USER = "user"
internal const val ROLE_ASSISTANT = "assistant"

// 历史行：raw = 原文供激活扫描，content = 包装后进消息，segments = 原生 wire 段（不许改写）；
// reasoning/thinkingSignatures = 思考回传载荷（透传，见 [PipelineHistoryMessage]）。
internal data class HistLine(
    val role: String,
    val raw: String,
    val content: String,
    val segments: List<HistorySegment> = emptyList(),
    val reasoning: String = "",
    val thinkingSignatures: List<String> = emptyList(),
    val images: List<PromptImage> = emptyList(),
    val videos: List<PromptVideo> = emptyList(),
)

// 宏上下文：{{user}}/{{persona}} 取配置，其余取覆盖后的卡字段原文。
internal fun macroContextOf(d: PipelineCard, config: PipelineConfig) = MacroContext(
    user = config.userName, char = d.name,
    description = d.description, personality = d.personality,
    scenario = d.scenario, persona = config.persona, mesExamplesRaw = d.mesExample,
    model = config.model,
    // 记忆六宏 + 技能目录宏取值源（suspend 侧已查库算好，此处只透传）
    memoryPools = config.memoryPools,
    skillCatalog = config.skillCatalog,
    // {{hasTool::*}} 门禁取值源 = 当步真实工具表（ChatGenerationRunner 每步现取后下传）
    toolNames = config.toolNames,
    extraMacros = config.extraMacros,
)

// 卡字段各自过一遍宏（nz 后 strip 非空才 apply）。
internal fun cfOf(d: PipelineCard, eng: TavernMacroResolver): Map<String, String> =
    CF_KEYS.associateWith { k ->
        val v = nz(d.field(k) ?: "")
        if (v.isNotBlank()) eng.apply(v) ?: v else v
    }

// 历史构造：nz → from_card 空落开场白 → strip 非空保留 → wrap；带 segments 的行不套 wrap（套壳破坏协议）。
internal fun buildHist(
    history: List<PipelineHistoryMessage>,
    firstMes: String,
    wrapRules: Map<String, String>,
): List<HistLine> {
    val out = mutableListOf<HistLine>()
    for (m in history) {
        var content = nz(m.content)
        if (content.isBlank() && m.fromCard && m.role == ROLE_ASSISTANT) content = firstMes
        // 结构化行：正文可为空也算在手（工具段/图片/视频自带内容），且不再套 wrap
        if (content.isNotBlank() || m.segments.isNotEmpty() || m.reasoning.isNotEmpty() || m.images.isNotEmpty() || m.videos.isNotEmpty()) {
            val wrapped = if (m.segments.isNotEmpty()) content else wrap(m.role, content, wrapRules)
            out += HistLine(m.role, content, wrapped, m.segments, m.reasoning, m.thinkingSignatures, m.images, m.videos)
        }
    }
    return out
}

// wrap()：模板存在且非空 → 替换 {content}；否则原样。
internal fun wrap(role: String, s: String, rules: Map<String, String>): String {
    val tpl = rules[role]
    return if (!tpl.isNullOrEmpty()) tpl.replace("{content}", s) else s
}