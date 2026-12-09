package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant

// appconfig·助手视图层：目标解析 + 详情渲染（纯角色卡元数据，运行配置请查看 global_config / session_config）。

internal suspend fun resolveTarget(
    deps: AppConfigDeps,
    call: ToolCallContext,
    explicitId: String?,
): Assistant? {
    val id = explicitId?.takeIf { it.isNotBlank() } ?: deps.assistantIdOf(call.sessionId)
    return id.takeIf { it.isNotBlank() }?.let { deps.assistants.getById(it) }
}

internal fun renderAssistant(a: Assistant): String = buildString {
    appendLine("助手 ${a.id}")
    appendLine("【角色卡】")
    appendLine("· name: ${a.name}")
    appendLine("· avatar: ${a.avatar.ifBlank { "（空）" }}")
    appendLine("· description: ${a.description.ifBlank { "（空）" }}")
    appendLine("· personality: ${a.personality.ifBlank { "（空）" }}")
    appendLine("· scenario: ${a.scenario.ifBlank { "（空）" }}")
    appendLine("· first_message: ${a.firstMessage.ifBlank { "（空）" }}")
    appendLine("· mes_examples: ${a.mesExamples.ifBlank { "（空）" }}")
    appendLine(
        "· alternate_greetings: ${a.alternateGreetings.size} 条（每条前 40 字）" +
            if (a.alternateGreetings.isEmpty()) "" else " → ${a.alternateGreetings.joinToString(" | ") { it.take(40) }}",
    )
}
