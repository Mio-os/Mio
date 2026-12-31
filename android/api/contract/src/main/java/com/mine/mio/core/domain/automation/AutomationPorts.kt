package com.mine.mio.core.domain.automation

import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.STORY_PRESET_ID
import com.mine.mio.core.model.appliesTo
import com.mine.mio.core.model.isSupportedSetup
import java.util.UUID
import kotlinx.coroutines.flow.first

// 自动化领域配置/动作辅助收口。

enum class AutomationDraftError { TITLE_REQUIRED, TRIGGER_REQUIRED, EXECUTION_INCOMPATIBLE, SCOPE_REQUIRED }

fun AutomationTask.draftError(): AutomationDraftError? = when {
    title.isBlank() -> AutomationDraftError.TITLE_REQUIRED
    triggers.isEmpty() && (enabled || recipe == null) -> AutomationDraftError.TRIGGER_REQUIRED
    (enabled || recipe == null) && !isSupportedSetup() -> AutomationDraftError.EXECUTION_INCOMPATIBLE
    anchorType != "GLOBAL" && anchorId.isBlank() -> AutomationDraftError.SCOPE_REQUIRED
    else -> null
}

suspend fun AutomationRepository.createFromDraft(
    draft: AutomationTask,
    sessionAssistantId: String?,
): AutomationCreateResult {
    check(draft.draftError() == null) { "Invalid automation task" }
    val now = System.currentTimeMillis()
    val task = draft.copy(id = "task-${UUID.randomUUID()}", title = draft.title.trim(), createdAt = now, updatedAt = now)
    return createWithBindings(task, task.bindingOverrides, sessionAssistantId)
}

fun AutomationTask.applyExecutionChange(change: (AutomationTask) -> AutomationTask): AutomationTask {
    val next = change(this)
    return if (!enabled && next.enabled && !next.isSupportedSetup()) this else next
}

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
