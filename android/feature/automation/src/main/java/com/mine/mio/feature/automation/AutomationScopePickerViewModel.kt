package com.mine.mio.feature.automation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch

class AutomationScopePickerViewModel(
    assistants: AssistantRepository,
    sessions: SessionRepository,
) : ViewModel() {
    internal val assistants = assistants.assistants.catch { e ->
        MineLog.w(TAG, "加载范围选择助手列表失败", e)
        emit(emptyList())
    }
    internal val mainSessions = sessions.observeMainSessions().catch { e ->
        MineLog.w(TAG, "加载范围选择会话列表失败", e)
        emit(emptyList())
    }
    internal var feedback by mutableStateOf(AutomationScopeFeedback())
        private set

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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "提交自动化范围选择失败", e)
            feedback = AutomationScopeFeedback(error = R.string.automation_scope_update_failed)
        } finally {
            if (feedback.saving) feedback = AutomationScopeFeedback()
        }
    }

    private companion object {
        const val TAG = "AutomationScopePickerVM"
    }
}
