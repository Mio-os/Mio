package com.mine.minechat.feature.automation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.domain.repository.SessionRepository

class AutomationScopePickerViewModel(
    assistants: AssistantRepository,
    private val sessions: SessionRepository,
) : ViewModel() {
    internal val assistants = assistants.assistants
    internal var feedback by mutableStateOf(AutomationScopeFeedback())
        private set

    internal fun observeSessions(assistantId: String) = sessions.observeByAssistant(assistantId)

    internal fun observeSession(sessionId: String) = sessions.observeById(sessionId)

    internal suspend fun submit(pick: suspend () -> AutomationScopeResult) {
        if (feedback.saving) return
        feedback = AutomationScopeFeedback(saving = true)
        try {
            val error = when (pick()) {
                AutomationScopeResult.APPLIED -> null
                AutomationScopeResult.MISSING_TASK -> R.string.automation_task_missing
                AutomationScopeResult.MISSING_SESSION -> R.string.automation_scope_reselect_session
            }
            feedback = AutomationScopeFeedback(error = error)
        } finally {
            if (feedback.saving) feedback = AutomationScopeFeedback()
        }
    }
}
