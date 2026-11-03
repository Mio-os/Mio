package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceContent
import com.mine.minechat.feature.voice.component.VoiceCreateDialog
import com.mine.minechat.feature.voice.component.VoiceDeleteDialog
import com.mine.minechat.feature.voice.component.VoiceProtocolSheet
import org.koin.androidx.compose.koinViewModel

/**
 * 语音配置**列表页**（入口：设置 › 功能配置 › 语音）。
 *
 * 形态 = **列表 + 新建（只填名称）+ 删除**，与提供商列表页同构：
 * 右上加号按当前页签方向弹「新建云配置」，创建后自动推入该条的配置页。
 *
 * 本件只做注入 + 收集 + 挂弹窗 + 消费「新建后打开详情」事件，
 * 真正的 UI 在 [VoiceContent]（无状态）。
 */
@Composable
fun VoiceScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    viewModel: VoiceViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingOpenId by viewModel.pendingOpenId.collectAsStateWithLifecycle()

    // 新建成功后自动进配置页（用户令：新建只是命名，配其余字段要进详情）
    LaunchedEffect(pendingOpenId) {
        pendingOpenId?.let { id ->
            viewModel.onPendingOpenConsumed()
            onOpenProfile(id)
        }
    }

    VoiceContent(
        state = state,
        onBack = onBack,
        onAddClick = viewModel::onCreateClick,
        onProfileClick = { onOpenProfile(it.id) },
        onToggleEnabled = viewModel::onToggleEnabled,
        onDeleteRequest = viewModel::onDeleteRequest,
    )

    when (state.createStage) {
        // 第一步：底部弹层选协议（TTS/ASR 各两项；单协议方向 VM 会直接跳第二步）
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
