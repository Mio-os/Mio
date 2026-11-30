package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID

// appconfig·助手视图层：目标解析 + 绑定翻译 + 详情渲染（工具类只管参数与回执，渲染住这里）。
// 单独成文件的理由：渲染段是纯字符串拼装，与写口无耦合，且守 300 行硬门。

// 目标助手：显式 id > 调用方所在会话归属（子代理/记忆会话按各自行解析）。
internal suspend fun resolveTarget(
    deps: AppConfigDeps,
    call: ToolCallContext,
    explicitId: String?,
): Assistant? {
    val id = explicitId?.takeIf { it.isNotBlank() } ?: deps.assistantIdOf(call.sessionId)
    return id.takeIf { it.isNotBlank() }?.let { deps.assistants.getById(it) }
}

// 绑定解析结果：把裸 id 翻成人读名，模型据此决定下一步调哪个工具。
internal class BindingNames(
    val presetName: String,
    val presetSource: PromptRouteResolver.PayloadSource,
    val bookNames: List<String>,
    val regexNames: List<String>,
    val privateBookId: String?,
    val privateBookEntries: Int,
)

internal suspend fun bindingNames(deps: AppConfigDeps, a: Assistant): BindingNames {
    // 预设名走管线同一个回落入口（绑定悬空 = 内置），避免与 ChatPromptAssembler 的判定分叉
    val payload = PromptRouteResolver.resolvePreset(
        configPresetId = a.presetId,
        lookup = deps.presets::getById,
        builtin = { deps.presets.getById(BUILTIN_PRESET_ID) },
    )
    val books = deps.worldBooks.getByIds(a.worldBookGroupIds)
    val regexes = a.regexGroupIds.mapNotNull { deps.regexGroups.getById(it) }.filter { it.ownerAssistantId == null || it.ownerAssistantId == a.id }
    val priv = deps.worldBooks.getPrivateForAssistant(a.id).firstOrNull()
    return BindingNames(
        presetName = payload?.preset?.name ?: "（未绑定）",
        presetSource = payload?.source ?: PromptRouteResolver.PayloadSource.BUILTIN,
        bookNames = books.map { it.name },
        regexNames = regexes.map { it.name },
        privateBookId = priv?.id,
        privateBookEntries = priv?.entries?.size ?: 0,
    )
}

// 详情渲染：角色卡 / 常用配置 / 绑定解析；备用开场白逐条返回摘要。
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
    appendLine("· preset_id: ${a.presetId.ifBlank { "（空 ⇒ 内置默认）" }} · world_book_enabled: ${a.worldBookEnabled} · regex_enabled: ${a.regexEnabled}")
    appendLine("· world_book_group_ids: ${a.worldBookGroupIds.ifEmpty { listOf("（无）") }.joinToString(", ")}")
    appendLine("· regex_group_ids: ${a.regexGroupIds.ifEmpty { listOf("（无）") }.joinToString(", ")}")
    appendLine("· compress: model=${a.compressModelId.ifBlank { "（复用聊天模型）" }} mode=${if (a.compressPrecompact) "预压缩" else "触顶压缩"} trigger=${a.compressTriggerPercent}% keep=${a.compressKeepPercent}% ratio=${a.compressRatio}")
    appendLine("· run_mode: ${a.runMode} · flow_id: ${a.flowId.ifBlank { "（未绑定）" }}")
    appendLine("· background: ${a.background.ifBlank { "（空）" }} · gradient: ${a.useGradientBackground} · opacity: ${a.backgroundOpacity}")
    appendLine("【绑定解析】")
    appendLine("· 生效预设: ${b.presetName}（来源 ${b.presetSource}）")
    appendLine("· 私有世界书: ${b.privateBookId ?: "（尚未创建）"}${if (b.privateBookId != null) "，${b.privateBookEntries} 条" else ""}")
    appendLine("· 引用世界书: ${b.bookNames.ifEmpty { listOf("（无）") }.joinToString("、")}")
    appendLine("· 引用正则: ${b.regexNames.ifEmpty { listOf("（无）") }.joinToString("、")}")
}
