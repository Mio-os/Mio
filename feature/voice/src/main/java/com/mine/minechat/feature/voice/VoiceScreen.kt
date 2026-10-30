package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceContent
import com.mine.minechat.feature.voice.component.VoiceCreateDialog
import com.mine.minechat.feature.voice.component.VoiceDeleteDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 语音配置页（入口：设置 › 功能配置 › 语音）。
 *
 * 形态 = **列表页 + 新建/删除**，与提供商列表页同构：
 * 每个页签（合成/识别）一份列表，右上加号按当前页签方向新建，卡片三点 → 删除。
 *
 * 本件只做注入 + 收集 + 挂弹窗，真正的 UI 在 [VoiceContent]（无状态）。
 */
@Composable
fun VoiceScreen(
    onBack: () -> Unit = {},
    viewModel: VoiceViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    VoiceContent(
        state = state,
        onBack = onBack,
        onAddClick = viewModel::onCreateClick,
        onDeleteRequest = viewModel::onDeleteRequest,
    )

    if (state.showCreateDialog) {
        VoiceCreateDialog(
            // 新建方向由「点加号时所在页签」决定，VM 已记在草稿态里
            kind = state.createKind,
            name = state.createName,
            model = state.createModel,
            baseUrl = state.createBaseUrl,
            apiKey = state.createApiKey,
            canSubmit = state.canCreate,
            onNameChange = viewModel::onCreateNameChange,
            onModelChange = viewModel::onCreateModelChange,
            onBaseUrlChange = viewModel::onCreateBaseUrlChange,
            onApiKeyChange = viewModel::onCreateApiKeyChange,
            onDismiss = viewModel::onCreateDismiss,
            onConfirm = viewModel::onCreateConfirm,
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
