package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.isSupportedSetup
import java.util.UUID

enum class AutomationDraftError { TITLE_REQUIRED, TRIGGER_REQUIRED, EXECUTION_INCOMPATIBLE, SCOPE_REQUIRED }

fun AutomationTask.draftError(): AutomationDraftError? = when {
    title.isBlank() -> AutomationDraftError.TITLE_REQUIRED
    triggers.isEmpty() && (enabled || recipe == null) -> AutomationDraftError.TRIGGER_REQUIRED
    (enabled || recipe == null) && !isSupportedSetup() -> AutomationDraftError.EXECUTION_INCOMPATIBLE
    anchorType != "GLOBAL" && anchorId.isBlank() -> AutomationDraftError.SCOPE_REQUIRED
    else -> null
}

suspend fun AutomationRepository.createFromDraft(draft: AutomationTask, sessionAssistantId: String?): AutomationCreateResult {
    check(draft.draftError() == null) { "Invalid automation task" }
    val now = System.currentTimeMillis()
    val task = draft.copy(id = "task-${UUID.randomUUID()}", title = draft.title.trim(), createdAt = now, updatedAt = now)
    return createWithBindings(task, task.bindingOverrides, sessionAssistantId)
}

fun AutomationTask.applyExecutionChange(change: (AutomationTask) -> AutomationTask): AutomationTask {
    val next = change(this)
    return if (!enabled && next.enabled && !next.isSupportedSetup()) this else next
}
