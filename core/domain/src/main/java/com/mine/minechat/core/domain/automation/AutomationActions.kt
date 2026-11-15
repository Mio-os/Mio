package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.STORY_PRESET_ID
import com.mine.minechat.core.model.appliesTo
import kotlinx.coroutines.flow.first

// A lifecycle slot uses the most specific enabled configuration for the current turn.
suspend fun AutomationRepository.actionFor(
    action: AutomationAction,
    sessionId: String,
    assistantId: String,
    presetId: String? = null,
): AutomationTask? = tasks.first().asSequence()
    .filter { it.action == action && it.enabled && it.appliesTo(sessionId, assistantId) }
    .filter { presetId == null || it.presetId.ifBlank { STORY_PRESET_ID } == presetId }
    .sortedWith(compareBy<AutomationTask> { scopeRank(it.anchorType) }.thenByDescending { it.updatedAt }.thenBy { it.id })
    .firstOrNull()

private fun scopeRank(scope: String): Int = when (scope) {
    "SESSION" -> 0
    "ASSISTANT" -> 1
    else -> 2
}

fun isStorySession(session: ChatSession, rules: List<AutomationTask>): Boolean {
    val preset = session.config?.presetId.orEmpty()
    return preset == STORY_PRESET_ID || (preset.isNotBlank() && rules.any {
        it.action == AutomationAction.STORY_SCENE && it.presetId == preset && it.appliesTo(session.id, session.assistantId)
    })
}
