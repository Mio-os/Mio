package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant

// appconfig·助手视图层：目标解析 + 绑定翻译 + 详情渲染。

internal suspend fun resolveTarget(
    deps: AppConfigDeps,
    call: ToolCallContext,
    explicitId: String?,
): Assistant? {
    val id = explicitId?.takeIf { it.isNotBlank() } ?: deps.assistantIdOf(call.sessionId)
    return id.takeIf { it.isNotBlank() }?.let { deps.assistants.getById(it) }
}

internal class BindingNames(
    val presetName: String,
    val presetSource: PromptRouteResolver.PayloadSource,
    val regexNames: List<String>,
)

internal suspend fun bindingNames(deps: AppConfigDeps, a: Assistant): BindingNames {
    val payload = PromptRouteResolver.resolvePreset(
        configPresetId = a.presetId,
        lookup = deps.presets::getById,
    )
    val regexes = a.regexGroupIds.mapNotNull { deps.regexGroups.getById(it) }
        .filter { it.ownerAssistantId == null || it.ownerAssistantId == a.id }
    return BindingNames(
        presetName = payload.preset.name,
        presetSource = payload.source,
        regexNames = regexes.map { it.name },
    )
}

internal fun renderAssistant(a: Assistant, b: BindingNames): String = buildString {
    appendLine("助手 ${a.id}")
    appendLine("【角色卡】")
    appendLine("· name: ${a.name}")
    appendLine("· description: ${a.description.ifBlank { "（空）" }}")
    appendLine("· personality: ${a.personality.ifBlank { "（空）" }}")
    appendLine("· scenario: ${a.scenario.ifBlank { "（空）" }}")
    appendLine("· first_message: ${a.firstMessage.ifBlank { "（空）" }}")
    appendLine("· mes_examples: ${a.mesExamples.ifBlank { "（空）" }}")
    appendLine(
        "· alternate_greetings: ${a.alternateGreetings.size} 条（每条前 40 字）" +
            if (a.alternateGreetings.isEmpty()) "" else " → ${a.alternateGreetings.joinToString(" | ") { it.take(40) }}",
    )
    appendLine("【配置】")
    appendLine("· model_id: ${a.modelId.ifBlank { "（未绑定）" }} · avatar: ${a.avatar.ifBlank { "（空）" }}")
    appendLine("· local_tools: ${a.localTools.ifEmpty { listOf("（全关）") }.joinToString(", ")}")
    appendLine(
        "· knowledge_base_id: ${a.knowledgeBaseId.ifBlank { "（未绑定）" }}" +
            " · workenv_id: ${a.workenvId.ifBlank { "（未绑定）" }}" +
            " · advanced_image_profile_id: ${a.advancedImageProfileId.ifBlank { "（未绑定）" }}" +
            " · video_profile_id: ${a.videoProfileId.ifBlank { "（未绑定）" }}" +
            " · image_model_id: ${a.imageModelId.ifBlank { "（未绑定）" }}",
    )
    appendLine("· preset_id: ${a.presetId.ifBlank { "（内置默认）" }} · regex_enabled: ${a.regexEnabled}")
    appendLine("· regex_group_ids: ${a.regexGroupIds.ifEmpty { listOf("（无）") }.joinToString(", ")}")
    appendLine("· compress: model=${a.compressModelId.ifBlank { "（复用聊天模型）" }} mode=${if (a.compressPrecompact) "预压缩" else "触顶压缩"} trigger=${a.compressTriggerPercent}% keep=${a.compressKeepPercent}% ratio=${a.compressRatio}")
    appendLine("· enabled_hooks: ${if (a.enabledHooks.isEmpty()) "（无）" else a.enabledHooks.joinToString(", ")}")
    appendLine("· background: ${a.background.ifBlank { "（空）" }} · gradient: ${a.useGradientBackground} · opacity: ${a.backgroundOpacity}")
    appendLine("【绑定解析】")
    appendLine("· 生效预设: ${b.presetName}（来源 ${b.presetSource}）")
    appendLine("· 引用显示正则: ${b.regexNames.ifEmpty { listOf("（无）") }.joinToString("、")}")
}
