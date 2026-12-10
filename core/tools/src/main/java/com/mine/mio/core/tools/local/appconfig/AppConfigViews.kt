package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.TavernPreset

// appconfig·视图层：助手目标解析 + 助手/预设结构渲染。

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

// 预设渲染：结构摘要（头 + 条目索引）+ 按需单条正文。长正文默认不返回，避免出口 24K 截断。
internal fun renderPreset(p: TavernPreset, contentOf: String?): String = buildString {
    appendLine("预设 ${p.id}｜${p.name}｜${p.entries.size} 条" + if (p.id in BUILTIN_PRESET_IDS) "｜内置(不可删)" else "")
    appendLine("squash_system_messages=${p.squashSystemMessages}")
    appendLine("条目：")
    p.entries.forEach { e ->
        appendLine(
            "· [${e.entryIndex}] ${e.identifier}｜${e.name}｜role=${e.role}｜enabled=${e.enabled}" +
                "｜marker=${e.marker}｜mounted=${e.mounted}｜正文 ${e.content.length} 字",
        )
    }
    if (contentOf != null) {
        val e = p.entries.firstOrNull { it.identifier == contentOf }
        appendLine(
            if (e == null) "（未找到条目 $contentOf）"
            else "\n—— 条目 ${e.identifier} 正文 ——\n${e.content.ifBlank { "（空）" }}",
        )
    }
}
