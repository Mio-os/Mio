package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceDetailContent
import org.koin.androidx.compose.koinViewModel

/**
 * 单条语音云配置的**配置页**薄壳（与提供商详情页同构）。
 *
 * 只做：注入 VM、按 id 载入、收集状态、把写口转成回调。
 * 真正的 UI 在 [VoiceDetailContent]（无状态）。
 */
@Composable
fun VoiceDetailScreen(
    profileId: String,
    onBack: () -> Unit = {},
    viewModel: VoiceDetailViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(profileId) { viewModel.load(profileId) }

    VoiceDetailContent(
        state = state,
        onBack = onBack,
        onNameChange = viewModel::onNameChange,
        onModelChange = viewModel::onModelChange,
        onVoiceChange = viewModel::onVoiceChange,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onPathChange = viewModel::onPathChange,
        onFormatChange = viewModel::onFormatSelect,
        onMaxCharsChange = { raw -> raw.toIntOrNull()?.let(viewModel::onMaxCharsChange) },
        onProtocolChange = viewModel::onProtocolSelect,
    )
}
