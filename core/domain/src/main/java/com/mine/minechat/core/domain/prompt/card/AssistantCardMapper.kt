package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.pipeline.PipelineCard
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.UserProfile

// [Assistant] ↔ 角色卡字段的唯一映射点：导卡建助手、整卡覆盖、导出与管线/宏上下文全在此收口。
// 卡字段七项（2026-11-11 用户令裁剪：系统指令/附加信息等九项已退役，系统提示由预设承载）。
object AssistantCardMapper {

    // 卡字段 → 新建助手：七字段整卡填充；id/modelId 由调用方生成，本机配置走默认。
    fun fromCard(fields: CharacterCardFields, id: String, modelId: String): Assistant = Assistant(
        id = id,
        name = fields.name,
        avatar = "",
        modelId = modelId,
        description = fields.description,
        personality = fields.personality,
        scenario = fields.scenario,
        firstMessage = fields.firstMessage,
        mesExamples = fields.mesExamples,
        alternateGreetings = fields.alternateGreetings,
    )

    // 卡字段 → 覆盖已有助手的七卡字段（整卡导入）；id/模型等本机配置原样保留。
    fun overlay(assistant: Assistant, fields: CharacterCardFields): Assistant = assistant.copy(
        name = fields.name,
        description = fields.description,
        personality = fields.personality,
        scenario = fields.scenario,
        firstMessage = fields.firstMessage,
        mesExamples = fields.mesExamples,
        alternateGreetings = fields.alternateGreetings,
    )

    // 助手 → 卡字段（导出方向）
    fun toCardFields(assistant: Assistant): CharacterCardFields = CharacterCardFields(
        name = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        firstMessage = assistant.firstMessage,
        mesExamples = assistant.mesExamples,
        alternateGreetings = assistant.alternateGreetings,
    )

    // 助手 → 管线卡视图（PromptBuilder 的 card 段）
    fun pipelineCardOf(assistant: Assistant): PipelineCard = PipelineCard(
        name = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        firstMes = assistant.firstMessage,
        mesExample = assistant.mesExamples,
    )

    // 助手 + 用户档案 → 宏上下文（开场白播种用）
    fun macroContextOf(assistant: Assistant, profile: UserProfile): MacroContext = MacroContext(
        user = profile.name,
        char = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        persona = profile.persona,
        mesExamplesRaw = assistant.mesExamples,
    )
}
