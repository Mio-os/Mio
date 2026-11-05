package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.pipeline.PipelineCard
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.UserProfile

// [Assistant] ↔ 角色卡字段的唯一映射点：导卡建助手、整卡覆盖、导出与管线/宏上下文全在此收口。
object AssistantCardMapper {

    // 卡字段 → 新建助手：16 字段整卡填充；id/modelId 由调用方生成，本机配置走默认。
    fun fromCard(fields: CharacterCardFields, id: String, modelId: String): Assistant = Assistant(
        id = id,
        name = fields.name,
        avatar = "",
        systemPrompt = "",
        modelId = modelId,
        description = fields.description,
        personality = fields.personality,
        scenario = fields.scenario,
        firstMessage = fields.firstMessage,
        mesExamples = fields.mesExamples,
        nickname = fields.nickname,
        groupOnlyGreetings = fields.groupOnlyGreetings,
        alternateGreetings = fields.alternateGreetings,
        mainPromptOverride = fields.systemPrompt,
        postHistoryInstructions = fields.postHistoryInstructions,
        creatorNotes = fields.creatorNotes,
        creator = fields.creator,
        characterVersion = fields.characterVersion,
        source = fields.source,
        cardTags = fields.tags,
    )

    // 卡字段 → 覆盖已有助手的 16 卡字段（整卡导入）；id/模型等本机配置原样保留。
    fun overlay(assistant: Assistant, fields: CharacterCardFields): Assistant = assistant.copy(
        name = fields.name,
        description = fields.description,
        personality = fields.personality,
        scenario = fields.scenario,
        firstMessage = fields.firstMessage,
        mesExamples = fields.mesExamples,
        nickname = fields.nickname,
        groupOnlyGreetings = fields.groupOnlyGreetings,
        alternateGreetings = fields.alternateGreetings,
        mainPromptOverride = fields.systemPrompt,
        postHistoryInstructions = fields.postHistoryInstructions,
        creatorNotes = fields.creatorNotes,
        creator = fields.creator,
        characterVersion = fields.characterVersion,
        source = fields.source,
        cardTags = fields.tags,
    )

    // 助手 → 卡字段（导出方向）
    fun toCardFields(assistant: Assistant): CharacterCardFields = CharacterCardFields(
        name = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        firstMessage = assistant.firstMessage,
        mesExamples = assistant.mesExamples,
        systemPrompt = assistant.mainPromptOverride,
        postHistoryInstructions = assistant.postHistoryInstructions,
        creatorNotes = assistant.creatorNotes,
        alternateGreetings = assistant.alternateGreetings,
        groupOnlyGreetings = assistant.groupOnlyGreetings,
        nickname = assistant.nickname,
        tags = assistant.cardTags,
        creator = assistant.creator,
        characterVersion = assistant.characterVersion,
        source = assistant.source,
    )

    // 助手 → 管线卡视图（PromptBuilder 的 card 段）：简单路线只取助手原生系统提示，预设路线取 mainPromptOverride（空白回落 systemPrompt）。
    fun pipelineCardOf(assistant: Assistant, simpleRoute: Boolean): PipelineCard = PipelineCard(
        name = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        firstMes = assistant.firstMessage,
        mesExample = assistant.mesExamples,
        systemPrompt = if (simpleRoute) {
            assistant.systemPrompt
        } else {
            assistant.mainPromptOverride.ifBlank { assistant.systemPrompt }
        },
        postHistoryInstructions = assistant.postHistoryInstructions,
        creatorNotes = assistant.creatorNotes,
        characterVersion = assistant.characterVersion,
    )

    // 助手 + 用户档案 → 宏上下文（开场白播种用；charPrompt = mainPromptOverride 空白回落 systemPrompt）
    fun macroContextOf(assistant: Assistant, profile: UserProfile): MacroContext = MacroContext(
        user = profile.name,
        char = assistant.name,
        description = assistant.description,
        personality = assistant.personality,
        scenario = assistant.scenario,
        persona = profile.persona,
        mesExamplesRaw = assistant.mesExamples,
        charPrompt = assistant.mainPromptOverride.ifBlank { assistant.systemPrompt },
        charInstruction = assistant.postHistoryInstructions,
        creatorNotes = assistant.creatorNotes,
        charVersion = assistant.characterVersion,
    )
}