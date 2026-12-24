package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.model.log.MineLog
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

private const val DRAFT_FULL_CHALLENGE_ID = "__draft_full__"

internal class ChatPermissionsViewModel(
    private val permissions: SessionPermissions,
    private val interactions: AgentInteractions,
    private val selection: ChatSelection,
) : ViewModel() {
    val activeNodeId = selection.activeNodeId

    fun observe(sessionId: String) = permissions.observe(sessionId)
    suspend fun attach(sessionId: String) = interactions.attach(sessionId)

    fun observeDraft(workspaceId: String) = selection.observeDraftPermission(workspaceId)

    fun setDraft(workspaceId: String, mode: SessionPermission, nodeId: String = selection.activeNodeId.value) {
        if (selection.activeNodeId.value == nodeId) {
            selection.setDraftPermission(workspaceId, mode, nodeId)
        }
    }

    fun select(sessionId: String, mode: SessionPermission) {
        viewModelScope.launch {
            runSuspendCatching { permissions.requestChange(sessionId, mode) }
                .onFailure { MineLog.w("ChatPermissions", "切换会话权限模式失败: sessionId=$sessionId, mode=$mode", it) }
        }
    }

    fun respond(sessionId: String, id: String, confirm: Boolean) {
        viewModelScope.launch {
            runSuspendCatching {
                if (confirm) permissions.confirmChange(sessionId, id)
                else permissions.cancelChange(sessionId, id)
            }.onFailure { MineLog.w("ChatPermissions", "响应权限确认失败: sessionId=$sessionId, id=$id, confirm=$confirm", it) }
        }
    }
}

@Composable
internal fun ChatPermissions(
    sessionId: String,
    workspaceId: String = "",
    enabled: Boolean,
    viewModel: ChatPermissionsViewModel = koinViewModel(),
): PermissionControls? {
    if (!enabled) return null
    val activeNodeId by viewModel.activeNodeId.collectAsStateWithLifecycle()
    if (sessionId.isEmpty()) {
        val scopedWs = workspaceId.trim().ifBlank { "default" }
        return key(activeNodeId, scopedWs) { DraftChatPermissions(activeNodeId, scopedWs, viewModel) }
    }
    return key(activeNodeId, sessionId) { ActiveChatPermissions(sessionId, viewModel) }
}

@Composable
private fun DraftChatPermissions(
    nodeId: String,
    workspaceId: String,
    viewModel: ChatPermissionsViewModel,
): PermissionControls {
    val draftFlow = remember(nodeId, workspaceId, viewModel) { viewModel.observeDraft(workspaceId) }
    val mode by draftFlow.collectAsStateWithLifecycle(SessionPermission.GUARDED)
    var pendingFullConfirm by remember(nodeId, workspaceId) { mutableStateOf(false) }

    if (pendingFullConfirm && LocalNavForeground.current) {
        ConfirmDialog(
            title = stringResource(R.string.chat_permission_confirm_title),
            message = stringResource(R.string.chat_permission_confirm_message),
            confirmLabel = stringResource(R.string.chat_permission_confirm),
            onConfirm = {
                pendingFullConfirm = false
                viewModel.setDraft(workspaceId, SessionPermission.FULL, nodeId)
            },
            onDismiss = { pendingFullConfirm = false },
        )
    }

    val state = remember(mode, pendingFullConfirm) {
        SessionPermissionState(
            mode = mode,
            challengeId = if (pendingFullConfirm) DRAFT_FULL_CHALLENGE_ID else null,
        )
    }
    val onSelect = remember(viewModel, nodeId, workspaceId, mode) {
        { target: SessionPermission ->
            if (target == SessionPermission.FULL && mode != SessionPermission.FULL) {
                pendingFullConfirm = true
            } else {
                pendingFullConfirm = false
                viewModel.setDraft(workspaceId, target, nodeId)
            }
        }
    }
    return remember(state, onSelect) { PermissionControls(state, true, onSelect) }
}

@Composable
private fun ActiveChatPermissions(sessionId: String, viewModel: ChatPermissionsViewModel): PermissionControls {
    val stateFlow = remember(sessionId, viewModel) { viewModel.observe(sessionId) }
    val state by stateFlow.collectAsStateWithLifecycle(SessionPermissionState())
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val attached by produceState<InteractionClient?>(null, sessionId, viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val client = runSuspendCatching { viewModel.attach(sessionId) }
                .onFailure { MineLog.w("ChatPermissions", "挂载会话交互通道失败: sessionId=$sessionId", it) }
                .getOrNull() ?: return@repeatOnLifecycle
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
    if (!LocalNavForeground.current) return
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
