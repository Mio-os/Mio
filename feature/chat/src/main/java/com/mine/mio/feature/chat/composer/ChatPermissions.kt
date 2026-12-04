package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.feature.chat.component.AskUserDialog
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.component.ShellApprovalDialog
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

data class PermissionControls(
    val state: SessionPermissionState,
    val enabled: Boolean,
    val select: (SessionPermission) -> Unit,
)

internal class ChatPermissionsViewModel(
    private val permissions: SessionPermissions,
    private val interactions: AgentInteractions,
) : ViewModel() {
    fun observe(sessionId: String) = permissions.observe(sessionId)
    suspend fun attach(sessionId: String) = interactions.attach(sessionId)

    fun select(sessionId: String, mode: SessionPermission) {
        viewModelScope.launch { permissions.requestChange(sessionId, mode) }
    }

    fun respond(sessionId: String, id: String, confirm: Boolean) {
        viewModelScope.launch {
            if (confirm) permissions.confirmChange(sessionId, id)
            else permissions.cancelChange(sessionId, id)
        }
    }

}

@Composable
internal fun ChatPermissions(
    sessionId: String,
    enabled: Boolean,
    viewModel: ChatPermissionsViewModel = koinViewModel(),
): PermissionControls? {
    if (!enabled) return null
    if (sessionId.isEmpty()) return PermissionControls(SessionPermissionState(), false) {}
    return key(sessionId) { ActiveChatPermissions(sessionId, viewModel) }
}

@Composable
private fun ActiveChatPermissions(sessionId: String, viewModel: ChatPermissionsViewModel): PermissionControls {
    val stateFlow = remember(sessionId, viewModel) { viewModel.observe(sessionId) }
    val state by stateFlow.collectAsStateWithLifecycle(SessionPermissionState())
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val attached by produceState<InteractionClient?>(null, sessionId, viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val client = viewModel.attach(sessionId) ?: return@repeatOnLifecycle
            value = client
            try {
                awaitCancellation()
            } finally {
                value = null
                client.close()
            }
        }
    }
    ChatPermissionDialogs(state, attached) { id, allow -> viewModel.respond(sessionId, id, allow) }
    val onSelect = remember(viewModel, sessionId) { { mode: com.mine.mio.core.model.SessionPermission -> viewModel.select(sessionId, mode) } }
    return remember(state, onSelect) { PermissionControls(state, true, onSelect) }
}

@Composable
private fun ChatPermissionDialogs(
    state: SessionPermissionState,
    client: InteractionClient?,
    respond: (String, Boolean) -> Unit,
) {
    val approvals = remember(client) { client?.approvals ?: flowOf(emptyList()) }
    val questions = remember(client) { client?.questions ?: flowOf(emptyList()) }
    val pending by approvals.collectAsStateWithLifecycle(emptyList())
    val asking by questions.collectAsStateWithLifecycle(emptyList())
    val challenge = state.challengeId
    if (challenge != null) {
        ConfirmDialog(
            title = stringResource(R.string.chat_permission_confirm_title),
            message = stringResource(R.string.chat_permission_confirm_message),
            confirmLabel = stringResource(R.string.chat_permission_confirm),
            onConfirm = { respond(challenge, true) },
            onDismiss = { respond(challenge, false) },
        )
    } else if (client != null) {
        val request = pending.firstOrNull()
        if (request != null) {
            ShellApprovalDialog(
                request = request,
                onDecision = { allow, rememberPattern ->
                    client.resolveApproval(request.id, allow, rememberPattern)
                },
            )
        } else asking.firstOrNull()?.let { question ->
            AskUserDialog(question = question, onAnswer = { client.answer(question.id, it) })
        }
    }
}

@Composable
internal fun permissionLabel(mode: SessionPermission): String = stringResource(
    when (mode) {
        SessionPermission.PLAN -> R.string.chat_permission_plan
        SessionPermission.GUARDED -> R.string.chat_permission_guarded
        SessionPermission.FULL -> R.string.chat_permission_full
    },
)
