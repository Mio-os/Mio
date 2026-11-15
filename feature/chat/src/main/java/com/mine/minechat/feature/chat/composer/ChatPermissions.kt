package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.domain.tool.SessionPermissions
import com.mine.minechat.core.model.SessionPermission
import com.mine.minechat.core.model.SessionPermissionState
import com.mine.minechat.core.model.SessionStorageAccess
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.component.ShellApprovalDialog
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

data class PermissionControls(
    val state: SessionPermissionState,
    val enabled: Boolean,
    val select: (SessionPermission) -> Unit,
)

internal class ChatPermissionsViewModel(private val permissions: SessionPermissions) : ViewModel() {
    fun observe(sessionId: String) = permissions.observe(sessionId)
    fun pending(sessionId: String) = permissions.pending(sessionId)
    fun attach(sessionId: String) = permissions.attachApprovalHost(sessionId)

    fun select(sessionId: String, mode: SessionPermission) {
        viewModelScope.launch { permissions.requestChange(sessionId, mode) }
    }

    fun respond(sessionId: String, id: String, confirm: Boolean) {
        viewModelScope.launch {
            if (confirm) permissions.confirmChange(sessionId, id)
            else permissions.cancelChange(sessionId, id)
        }
    }

    fun approve(sessionId: String, id: String, allow: Boolean) = permissions.resolve(sessionId, id, allow)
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
    val pendingFlow = remember(sessionId, viewModel) { viewModel.pending(sessionId) }
    val state by stateFlow.collectAsStateWithLifecycle(SessionPermissionState())
    val pending by pendingFlow.collectAsStateWithLifecycle(emptyList())
    LifecycleResumeEffect(sessionId, viewModel) {
        val host = viewModel.attach(sessionId)
        onPauseOrDispose { host.close() }
    }
    val challenge = state.challengeId
    if (challenge != null) {
        ConfirmDialog(
            title = stringResource(R.string.chat_permission_confirm_title),
            message = stringResource(R.string.chat_permission_confirm_message) + "\n\n" + storageLabel(state.storage),
            confirmLabel = stringResource(R.string.chat_permission_confirm),
            onConfirm = { viewModel.respond(sessionId, challenge, true) },
            onDismiss = { viewModel.respond(sessionId, challenge, false) },
        )
    } else {
        pending.firstOrNull()?.let { request ->
            ShellApprovalDialog(
                request = request,
                onDecision = { viewModel.approve(sessionId, request.id, it) },
            )
        }
    }
    return PermissionControls(state, true) { viewModel.select(sessionId, it) }
}

@Composable
internal fun permissionLabel(mode: SessionPermission): String = stringResource(
    when (mode) {
        SessionPermission.PLAN -> R.string.chat_permission_plan
        SessionPermission.GUARDED -> R.string.chat_permission_guarded
        SessionPermission.FULL -> R.string.chat_permission_full
    },
)

@Composable
internal fun storageLabel(storage: SessionStorageAccess): String = stringResource(
    when (storage) {
        SessionStorageAccess.NONE -> R.string.chat_permission_storage_none
        SessionStorageAccess.SUBDIRECTORY -> R.string.chat_permission_storage_directory
        SessionStorageAccess.SHARED -> R.string.chat_permission_storage_shared
        SessionStorageAccess.SHARED_UNAVAILABLE -> R.string.chat_permission_storage_unavailable
    },
)
