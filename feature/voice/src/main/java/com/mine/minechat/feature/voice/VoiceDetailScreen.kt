package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceDetailContent
import org.koin.androidx.compose.koinViewModel

// 单条语音配置的配置页薄壳：注入 VM、按 id 载入、收集状态、转回调；UI 在 VoiceDetailContent。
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
    )
}
