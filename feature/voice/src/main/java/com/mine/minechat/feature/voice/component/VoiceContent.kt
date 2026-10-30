package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.VoiceSettings
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceUiState

/**
 * 语音服务页内容（无状态：只收 [state] + 回调）。
 *
 * 两个方向各一个分区：**语音合成（TTS，出声）** 与 **语音识别（ASR，出字）**。
 * 每区三行：提供商（选）、模型（可手填）、以及 TTS 特有的音色/格式/分段。
 *
 * ## 为什么模型是「输入框 + 候选」而不是纯下拉
 *
 * 语音模型名通常不在明文模型表里（`FunAudioLLM/SenseVoiceSmall`、`whisper-1` 之类
 * 未必挂载成 chat 模型）。纯下拉会让「接一个自定义部署」变成不可能；
 * 纯输入框则让人不确定该填什么。两者并存：候选给参考，输入框给自由。
 *
 * ## 未接入时的提示
 *
 * 提供商没选时，模型行禁用并提示「请先选择提供商」——不给一个填了也没用的框。
 */
@Composable
internal fun VoiceContent(
    state: VoiceUiState,
    onBack: () -> Unit,
    actions: VoiceActions,
) {
    SettingsPage(
        title = stringResource(R.string.voice_title),
        onBack = onBack,
    ) {
        Text(
            text = stringResource(R.string.voice_page_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TtsSection(state = state, actions = actions)
        AsrSection(state = state, actions = actions)
    }
}

/** 语音合成分区。 */
@Composable
private fun TtsSection(state: VoiceUiState, actions: VoiceActions) {
    val settings = state.settings
    CardGroup(title = { Text(stringResource(R.string.voice_tts_section)) }) {
        item(
            onClick = { actions.openProvider(VoiceTarget.Tts) },
            headlineContent = { Text(stringResource(R.string.voice_provider)) },
            supportingContent = {
                Text(state.ttsProviderName ?: stringResource(R.string.voice_not_selected))
            },
        )
        item(
            onClick = { actions.openModel(VoiceTarget.Tts) },
            headlineContent = { Text(stringResource(R.string.voice_model)) },
            supportingContent = {
                Text(settings.ttsModel.ifBlank { stringResource(R.string.voice_model_hint) })
            },
        )
    }

    // 模型名可手填：候选里没有的（自定义部署）也必须能填进去
    EditorTextField(
        label = stringResource(R.string.voice_model),
        value = settings.ttsModel,
        onValueChange = actions.onTtsModelChange,
        placeholder = stringResource(R.string.voice_model_placeholder),
    )

    EditorTextField(
        label = stringResource(R.string.voice_tts_voice),
        value = settings.ttsVoice,
        onValueChange = actions.onTtsVoiceChange,
        placeholder = stringResource(R.string.voice_tts_voice_placeholder),
    )

    CardGroup(title = { Text(stringResource(R.string.voice_tts_output)) }) {
        item(
            onClick = { actions.openFormat() },
            headlineContent = { Text(stringResource(R.string.voice_tts_format)) },
            supportingContent = { Text(settings.ttsFormat.uppercase()) },
        )
    }

    EditorTextField(
        label = stringResource(R.string.voice_tts_max_chars),
        value = settings.ttsMaxCharsPerSegment.toString(),
        onValueChange = actions.onTtsMaxCharsChange,
        keyboardType = KeyboardType.Number,
        supportingText = stringResource(
            R.string.voice_tts_max_chars_hint,
            VoiceSettings.MIN_CHARS_PER_SEGMENT,
            VoiceSettings.MAX_CHARS_PER_SEGMENT,
        ),
    )

    VoiceStatusLine(ready = state.ttsReady)
}

/** 语音识别分区。 */
@Composable
private fun AsrSection(state: VoiceUiState, actions: VoiceActions) {
    val settings = state.settings
    CardGroup(title = { Text(stringResource(R.string.voice_asr_section)) }) {
        item(
            onClick = { actions.openProvider(VoiceTarget.Asr) },
            headlineContent = { Text(stringResource(R.string.voice_provider)) },
            supportingContent = {
                Text(state.asrProviderName ?: stringResource(R.string.voice_not_selected))
            },
        )
        item(
            onClick = { actions.openModel(VoiceTarget.Asr) },
            headlineContent = { Text(stringResource(R.string.voice_model)) },
            supportingContent = {
                Text(settings.asrModel.ifBlank { stringResource(R.string.voice_model_hint) })
            },
        )
    }

    EditorTextField(
        label = stringResource(R.string.voice_model),
        value = settings.asrModel,
        onValueChange = actions.onAsrModelChange,
        placeholder = stringResource(R.string.voice_asr_model_placeholder),
    )

    VoiceStatusLine(ready = state.asrReady)
}

/** 一行接入状态：绿=可用、灰=未配置。 */
@Composable
private fun VoiceStatusLine(ready: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        Text(
            text = stringResource(
                if (ready) R.string.voice_status_ready else R.string.voice_status_not_ready,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (ready) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}
