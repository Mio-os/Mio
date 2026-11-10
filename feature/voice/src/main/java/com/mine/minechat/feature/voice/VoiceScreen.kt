package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.component.VoiceContent
import com.mine.minechat.feature.voice.component.VoiceCreateDialog
import com.mine.minechat.feature.voice.component.VoiceDeleteDialog
import com.mine.minechat.feature.voice.component.VoiceProtocolSheet
import org.koin.androidx.compose.koinViewModel

// 语音配置列表页薄壳：注入 VM、收集状态、挂新建/删除弹窗；真正 UI 在 VoiceContent。
// onOpenProfile 带整对象（详情页首帧兜底快照）。
@Composable
fun VoiceScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (VoiceProfile) -> Unit = {},
    viewModel: VoiceViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingOpenProfile by viewModel.pendingOpenProfile.collectAsStateWithLifecycle()

    // 新建成功后自动进配置页
    LaunchedEffect(pendingOpenProfile) {
        pendingOpenProfile?.let { profile ->
            viewModel.onPendingOpenConsumed()
            onOpenProfile(profile)
        }
    }

    VoiceContent(
        state = state,
        onBack = onBack,
        onAddClick = viewModel::onCreateClick,
        onProfileClick = onOpenProfile,
        onToggleEnabled = viewModel::onToggleEnabled,
        onDeleteRequest = viewModel::onDeleteRequest,
    )

    when (state.createStage) {
        // 第一步：底部弹层选协议
        VoiceCreateStage.Protocol -> VoiceProtocolSheet(
            protocols = state.createProtocols,
            selected = state.createProtocol,
            onSelect = viewModel::onCreateProtocolPick,
            onDismiss = viewModel::onCreateProtocolDismiss,
        )
        // 第二步：名称弹窗
        VoiceCreateStage.Name -> VoiceCreateDialog(
            name = state.createName,
            canSubmit = state.canCreate,
            onNameChange = viewModel::onCreateNameChange,
            onDismiss = viewModel::onCreateNameDismiss,
            onConfirm = viewModel::onCreateConfirm,
        )
        VoiceCreateStage.None -> Unit
    }

    if (state.showDeleteDialog) {
        VoiceDeleteDialog(
            name = state.deleteTargetName,
            onDismiss = viewModel::onDeleteDismiss,
            onConfirm = viewModel::onDeleteConfirm,
        )
    }
}
