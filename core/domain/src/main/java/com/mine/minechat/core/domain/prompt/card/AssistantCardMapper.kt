package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.pipeline.PipelineCard
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.UserProfile

/**
 * [Assistant] ↔ 角色卡字段的**唯一映射点**（2026-10-20 收口：此前 16 字段映射在
 * AssistantViewModel.onCreateFromCard / AssistantEditViewModel.onImportCard /
 * CharacterCardWriter.dataOf 三处手抄，外加 ChatPromptAssembler.cardOf 十字段与
 * ChatGreetingSeeder.resolveMacros 宏上下文两处部分拷贝——五处各自演化即漂移温床）。
 *
 * 两条落位规则唯一出处（改字段落位只改这里）：
 *  - `system_prompt` ↔ [Assistant.mainPromptOverride]（[Assistant.systemPrompt] 是助手原生
 *    字段，不属卡面：导入不写、导出不带）；
 *  - 管线卡 [PipelineCard.systemPrompt] 按**路线分叉**（st-boundary.md 预设路由铁律）：
 *    简单路线 = 只取助手原生 systemPrompt（零注入）；预设路线 = mainPromptOverride 空白
 *    回落 systemPrompt（[MacroContext.charPrompt] 同口径）。
 */
object AssistantCardMapper {

    /**
     * 卡字段 → 新建助手（导卡建助手）：16 字段整卡填充。
     * 本机壳参数：[id]/[modelId] 由调用方生成；avatar/systemPrompt 留空（头像不在卡 JSON 键面；
     * 原生系统提示不属卡面）；其余本机配置全走默认。内嵌书/正则的落库仍由调用方处理。
     */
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

    /** 卡字段 → 覆盖已有助手的 16 卡字段（整卡导入）：id/模型/背景/采样/思考/绑定等本机配置原样保留。 */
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

    /** 助手 → 卡字段（导出方向；[CharacterCardWriter] 的 data 16 键由此序列化）。 */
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

    /**
     * 助手 → 管线卡视图（PromptBuilder 两路入参的 card 段）。
     * systemPrompt 路线分叉：[simpleRoute] = true 简单路线**只取助手级「系统提示」**
     * （mainPromptOverride 是「覆盖预设」的位，无预设可覆盖 ⇒ 整条落空）；
     * false 预设路线 = mainPromptOverride（空白回落 systemPrompt——卡导入置空时预设路线退助手提示）。
     * 其余字段两路同构（都不作为消息注入，只在宏上下文/CF 中可见）。
     */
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

    /** 助手 + 用户档案 → 宏上下文（开场白播种用；charPrompt = mainPromptOverride 空白回落 systemPrompt）。 */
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
