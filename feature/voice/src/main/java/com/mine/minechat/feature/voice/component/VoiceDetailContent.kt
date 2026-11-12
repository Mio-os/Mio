package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceDetailUiState

// 单条语音配置的配置页内容：协议只读行 + 公共编辑字段 + TTS 专属三项，编辑即落库无保存按钮。
@Composable
internal fun VoiceDetailContent(
    state: VoiceDetailUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onVoiceChange: (String) -> Unit,
    onInstructionChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    val draft = state.draft
    // 空态要双轴居中 ⇒ 需有界高度，故关掉骨架滚动
    val showEmptyState = state.loaded && state.notFound

    SettingsPage(
        title = state.savedName.ifBlank { stringResource(R.string.voice_detail_title) },
        onBack = onBack,
        // 滚动归属二选一：表单交给骨架滚；空态关掉骨架滚（否则无限高度约束崩）。
        contentScrollable = !showEmptyState,
    ) {
        when {
            !state.loaded -> Unit // 载入中：骨架已在，不留白屏闪烁
            state.notFound -> EmptyStateHint(
                text = stringResource(R.string.voice_detail_not_found),
                modifier = Modifier.fillMaxSize(),
            )
            else -> VoiceConfigForm(
                draft = draft,
                onNameChange = onNameChange,
                onModelChange = onModelChange,
                onVoiceChange = onVoiceChange,
                onInstructionChange = onInstructionChange,
                onBaseUrlChange = onBaseUrlChange,
                onApiKeyChange = onApiKeyChange,
                onPathChange = onPathChange,
                onFormatChange = onFormatChange,
                onMaxCharsChange = onMaxCharsChange,
            )
        }
    }
}

// 表单主体：协议（只读）→ 名称 / 模型 → 连接三项 → 合成专属（仅 TTS）。
@Composable
private fun VoiceConfigForm(
    draft: VoiceProfile,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onVoiceChange: (String) -> Unit,
    onInstructionChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    // 不自套 verticalScroll：滚动由 SettingsPage 骨架承担。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        // 协议只读：创建时选定，事后不可改
        ReadOnlyFieldRow(
            label = stringResource(R.string.voice_detail_protocol),
            value = draft.protocol.label,
        )

        EditorTextField(
            label = stringResource(R.string.voice_create_name),
            value = draft.name,
            onValueChange = onNameChange,
            placeholder = stringResource(R.string.voice_create_name_placeholder),
        )

        EditorTextField(
            label = stringResource(R.string.voice_model),
            value = draft.model,
            onValueChange = onModelChange,
            placeholder = stringResource(
                if (draft.kind == VoiceKind.TTS) R.string.voice_model_placeholder
                else R.string.voice_asr_model_placeholder,
            ),
            supportingText = stringResource(R.string.voice_detail_model_hint),
            isError = draft.model.isBlank(),
        )

        // 服务地址：清空则回落到协议默认（placeholder 可见）
        EditorTextField(
            label = stringResource(R.string.voice_detail_base_url),
            value = draft.baseUrl,
            onValueChange = onBaseUrlChange,
            placeholder = draft.protocol.defaultBaseUrl(draft.kind),
        )

        EditorTextField(
            label = stringResource(R.string.voice_detail_path),
            value = draft.path,
            onValueChange = onPathChange,
            placeholder = draft.protocol.defaultPath(draft.kind),
        )

        EditorTextField(
            label = stringResource(R.string.voice_create_api_key),
            value = draft.apiKey,
            onValueChange = onApiKeyChange,
            placeholder = stringResource(R.string.voice_create_api_key_hint),
        )

        if (draft.kind == VoiceKind.TTS) {
            TtsOnlyFields(
                draft = draft,
                onVoiceChange = onVoiceChange,
                onInstructionChange = onInstructionChange,
                onFormatChange = onFormatChange,
                onMaxCharsChange = onMaxCharsChange,
            )
        }
    }
}

// TTS 专属：音色 / 风格指令（仅 MiMo）/ 音频格式（弹层单选）/ 单段字符上限。
@Composable
private fun TtsOnlyFields(
    draft: VoiceProfile,
    onVoiceChange: (String) -> Unit,
    onInstructionChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    var showFormats by remember { mutableStateOf(false) }

    EditorTextField(
        label = stringResource(R.string.voice_tts_voice),
        value = draft.voice,
        onValueChange = onVoiceChange,
        placeholder = stringResource(R.string.voice_tts_voice_placeholder),
    )

    // 风格指令：MiMo 专有（作为 user 消息），其余协议无此通道故不显示——避免填了不生效
    if (draft.protocol == VoiceProtocol.MiMo) {
        EditorTextField(
            label = stringResource(R.string.voice_tts_instruction),
            value = draft.instruction,
            onValueChange = onInstructionChange,
            minLines = 3,
            placeholder = stringResource(R.string.voice_tts_instruction_placeholder),
            supportingText = stringResource(R.string.voice_tts_instruction_hint),
        )
    }

    // 格式：只读值行 + 点开公共单选弹层
    ReadOnlyFieldRow(
        label = stringResource(R.string.voice_tts_format),
        value = draft.format.uppercase(),
        onClick = { showFormats = true },
    )

    EditorTextField(
        label = stringResource(R.string.voice_tts_max_chars),
        value = draft.maxCharsPerSegment.toString(),
        onValueChange = onMaxCharsChange,
        keyboardType = KeyboardType.Number,
        supportingText = stringResource(
            R.string.voice_tts_max_chars_hint,
            VoiceProfile.MIN_CHARS_PER_SEGMENT,
            VoiceProfile.MAX_CHARS_PER_SEGMENT,
        ),
    )

    if (showFormats) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.voice_tts_format),
            options = VoiceFormats.map { OptionPickerItem(id = it, label = it.uppercase()) },
            selectedId = draft.format,
            onSelect = onFormatChange,
            onDismiss = { showFormats = false },
        )
    }
}
