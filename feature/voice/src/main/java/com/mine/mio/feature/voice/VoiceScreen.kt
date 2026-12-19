package com.mine.mio.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.feature.voice.component.VoiceContent
import com.mine.mio.feature.voice.component.VoiceDeleteDialog
import com.mine.mio.feature.voice.component.VoiceProtocolSheet

@Composable
fun VoiceScreen(
    kind: VoiceKind,
    onOpenProfile: (VoiceProfile) -> Unit,
    viewModel: VoiceViewModel,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    VoiceContent(
        kind = kind,
        profiles = state.profilesOf(kind),
        onProfileClick = onOpenProfile,
        onDeleteRequest = viewModel::onDeleteRequest,
    )
}

@Composable
fun VoiceProfileDialogs(
    viewModel: VoiceViewModel,
    onOpenProfile: (VoiceProfile) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingOpenProfile by viewModel.pendingOpenProfile.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbar.show(it) }
    }

    // 新建成功后自动进配置页
    LaunchedEffect(pendingOpenProfile) {
        pendingOpenProfile?.let { profile ->
            viewModel.onPendingOpenConsumed()
            onOpenProfile(profile)
        }
    }

    if (state.showTemplateSheet) {
        VoiceProtocolSheet(
            protocols = state.createProtocols,
            kind = state.createKind,
            onSelect = viewModel::onCreateProtocolPick,
            onDismiss = viewModel::onCreateProtocolDismiss,
        )
    }

    if (state.showDeleteDialog) {
        VoiceDeleteDialog(
            name = state.deleteTargetName,
            onDismiss = viewModel::onDeleteDismiss,
            onConfirm = viewModel::onDeleteConfirm,
        )
    }
}

@Preview
@Composable
private fun VoiceTabPreview() = MioTheme { VoiceContent(VoiceKind.ASR, emptyList(), {}, {}) }
