package com.mine.minechat.feature.voice.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceUiState

/**
 * 语音服务页内容（无状态：只收 [VoiceUiState] + [onBack]）。
 *
 * 两个方向各自一个分区：**语音合成（TTS，出声）** 与 **语音识别（ASR，出字）**。
 * 每区只暴露一个当下事实——「是否已接入」＝服务地址非空，值来自状态，不由本件推断。
 * M1 还没有写入路径，故两区恒显示「未接入」；端点编辑随接口层接入，页面结构不变。
 */
@Composable
internal fun VoiceContent(
    state: VoiceUiState,
    onBack: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.voice_title),
        onBack = onBack,
    ) {
        VoiceServiceGroup(
            title = stringResource(R.string.voice_tts_section),
            supporting = state.ttsEndpoint.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.voice_unconfigured_hint),
            configured = state.ttsConfigured,
        )
        VoiceServiceGroup(
            title = stringResource(R.string.voice_asr_section),
            supporting = state.asrEndpoint.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.voice_unconfigured_hint),
            configured = state.asrConfigured,
        )
    }
}

/** 单个方向的服务分区：地址行 + 尾部接入状态（已接入 = primary / 未接入 = onSurfaceVariant）。 */
@Composable
private fun VoiceServiceGroup(
    title: String,
    supporting: String,
    configured: Boolean,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(title) }) {
        item(
            headlineContent = { Text(stringResource(R.string.voice_endpoint)) },
            supportingContent = { Text(supporting) },
            trailingContent = {
                Text(
                    text = stringResource(
                        if (configured) R.string.voice_status_configured else R.string.voice_status_unconfigured,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (configured) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun VoiceContentUnconfiguredPreview() {
    MineChatTheme {
        VoiceContent(state = VoiceUiState(), onBack = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun VoiceContentConfiguredPreview() {
    MineChatTheme {
        VoiceContent(
            state = VoiceUiState(
                ttsEndpoint = "https://api.example.com/v1/audio/speech",
                ttsVoice = "alloy",
                asrEndpoint = "https://api.example.com/v1/audio/transcriptions",
            ),
            onBack = {},
        )
    }
}
