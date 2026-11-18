package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.automation.navigation.AutomationScopeAssistantRoute
import com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal data class AutomationScopeUiState(
    val type: String,
    val assistant: Assistant? = null,
    val assistantId: String? = null,
    val sessionId: String? = null,
    val sessionState: AutomationScopeSessionState = AutomationScopeSessionState.Loading,
    val fixed: Boolean = false,
) {
    fun picker(mode: AutomationScopePickerMode) = AutomationScopeAssistantRoute(mode, assistantId, sessionId)
    val session: ChatSession? get() = (sessionState as? AutomationScopeSessionState.Loaded)?.session
}

internal sealed interface AutomationScopeSessionState {
    data object Loading : AutomationScopeSessionState
    data class Loaded(val session: ChatSession?) : AutomationScopeSessionState
}

@Composable
internal fun automationScopeState(
    task: AutomationTask,
    assistants: List<Assistant>,
    fixed: Boolean,
    observeSession: (String) -> Flow<ChatSession?>,
): AutomationScopeUiState {
    val sessionId = task.anchorId.takeIf { task.anchorType == "SESSION" && it.isNotBlank() }
    val sessionState = if (sessionId == null) AutomationScopeSessionState.Loading else key(sessionId) {
        val flow = remember(sessionId) { observeSession(sessionId).map { AutomationScopeSessionState.Loaded(it) } }
        flow.collectAsStateWithLifecycle<AutomationScopeSessionState>(AutomationScopeSessionState.Loading).value
    }
    val assistantId = if (task.anchorType == "ASSISTANT") task.anchorId
        else (sessionState as? AutomationScopeSessionState.Loaded)?.session?.assistantId
    return AutomationScopeUiState(
        type = task.anchorType,
        assistant = assistants.firstOrNull { it.id == assistantId },
        assistantId = assistantId,
        sessionId = sessionId,
        sessionState = sessionState,
        fixed = fixed,
    )
}
