package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.component.VoiceDetailContent
import org.koin.androidx.compose.koinViewModel

// 单条语音配置的配置页薄壳：注入 VM、按 id 载入、收集状态、转回调；UI 在 VoiceDetailContent。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun VoiceDetailScreen(
    profileId: String,
    fallback: VoiceProfile? = null,
    onBack: () -> Unit = {},
    viewModel: VoiceDetailViewModel = koinViewModel(),
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.takeIf { it.id == profileId }?.let(viewModel::seed); true }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel) { viewModel.events.collect { snackbar.show(it) } }
    LaunchedEffect(profileId) { viewModel.load(profileId) }

    VoiceDetailContent(
        state = state,
        onBack = onBack,
        onSave = viewModel::save,
        onNameChange = viewModel::onNameChange,
        onModelChange = viewModel::onModelChange,
        onVoiceChange = viewModel::onVoiceChange,
        geminiVoiceField = { draft -> GeminiVoiceField(draft, viewModel::selectVoice) },
        onInstructionChange = viewModel::onInstructionChange,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onPathChange = viewModel::onPathChange,
        onFormatChange = viewModel::onFormatSelect,
        onPlaybackModeChange = viewModel::onPlaybackModeSelect,
        onEnabledChange = viewModel::onEnabledChange,
    )
}

@Preview(showBackground = true)
@Composable
private fun VoiceDetailPreview() {
    val draft = VoiceProfile(id = "sample", name = "语音合成", model = "tts-1", voice = "alloy")
    MineChatTheme {
        VoiceDetailContent(
            state = VoiceDetailUiState(draft = draft, savedName = draft.name, loaded = true),
            onBack = {}, onNameChange = {}, onModelChange = {}, onVoiceChange = {},
            onInstructionChange = {}, onBaseUrlChange = {}, onApiKeyChange = {},
            onPathChange = {}, onFormatChange = {}, onSave = {},
        )
    }
}
