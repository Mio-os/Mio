package com.mine.mio.feature.voice.component

import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.ProfileConnectionSection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.model.TtsPlaybackMode
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.feature.voice.R
import com.mine.mio.feature.voice.VoiceDetailUiState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 语音配置草稿由详情页持有，保存后更新顶栏名称。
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
    onSave: () -> Unit,
    onPlaybackModeChange: (TtsPlaybackMode) -> Unit = {},
    onEnabledChange: (Boolean) -> Unit = {},
    geminiVoiceField: @Composable (VoiceProfile) -> Unit = {},
) {
    val draft = state.draft
    val showUnseededLoadError = state.loaded && state.loadError != null && state.draft.id.isBlank()
    // 空态/错误态要双轴居中 ⇒ 需有界高度，故关掉骨架滚动
    val showEmptyState = state.loaded && (state.notFound || showUnseededLoadError)

    SettingsPage(
        title = state.savedName.ifBlank { stringResource(R.string.voice_detail_title) },
        onBack = onBack,
        // 滚动归属二选一：表单交给骨架滚；空态/错误态关掉骨架滚（否则无限高度约束崩）。
        contentScrollable = !showEmptyState,
        topBarActions = {
            if (state.loaded && !state.notFound && !showUnseededLoadError) {
                MioTextButton(onClick = onSave, enabled = state.canSave) {
                    Text("保存")
                }
            }
        },
    ) {
        when {
            !state.loaded -> Unit // 载入中：骨架已在，不留白屏闪烁
            state.notFound -> EmptyStateHint(
                text = stringResource(R.string.voice_detail_not_found),
                modifier = Modifier.fillMaxSize(),
            )
            showUnseededLoadError -> EmptyStateHint(
                text = state.loadError.orEmpty(),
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
                onPlaybackModeChange = onPlaybackModeChange,
                onEnabledChange = onEnabledChange,
                geminiVoiceField = geminiVoiceField,
            )
        }
    }
}

// 两个方向共用连接分组，能力参数按当前语音协议显示。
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
    onPlaybackModeChange: (TtsPlaybackMode) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    geminiVoiceField: @Composable (VoiceProfile) -> Unit,
) {
    // 不自套 verticalScroll：滚动由 SettingsPage 骨架承担。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        SheetDetailSection("基本信息") {
            EditorTextField(stringResource(R.string.voice_create_name), draft.name, onNameChange)
            ReadOnlyFieldRow(stringResource(R.string.voice_detail_protocol), draft.protocol.label)
        }
        VoiceConnectionFields(draft, onBaseUrlChange, onPathChange, onApiKeyChange)
        if (draft.kind == VoiceKind.TTS || draft.requiresModel) {
            SheetDetailSection(if (draft.kind == VoiceKind.TTS) "合成参数" else "识别参数") {
                if (draft.requiresModel) VoiceModelField(draft, onModelChange)
                if (draft.kind == VoiceKind.TTS) {
                    if (draft.protocol == VoiceProtocol.Gemini) geminiVoiceField(draft) else TtsVoiceField(draft, onVoiceChange)
                    TtsOnlyFields(draft, onInstructionChange, onFormatChange, onPlaybackModeChange)
                }
            }
        }
        SheetDetailSection("行为") {
            PlainToggleRow(
                label = stringResource(R.string.voice_enabled_label),
                checked = draft.enabled,
                onCheckedChange = onEnabledChange,
            )
        }
    }
}

@Composable
private fun VoiceModelField(draft: VoiceProfile, onModelChange: (String) -> Unit) {
    val isResource = draft.protocol == VoiceProtocol.Doubao
    EditorTextField(
        label = stringResource(if (isResource) R.string.voice_resource_id else R.string.voice_model),
        value = draft.model,
        onValueChange = onModelChange,
        isError = draft.model.isBlank(),
        supportingText = if (draft.model.isBlank() && !isResource) {
            stringResource(R.string.voice_detail_model_hint)
        } else null,
    )
}

@Composable
private fun VoiceConnectionFields(
    draft: VoiceProfile,
    onBaseUrlChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
) {
    ProfileConnectionSection(
        address = {
            EditorTextField(stringResource(R.string.voice_detail_base_url), draft.baseUrl, onBaseUrlChange,
                keyboardType = KeyboardType.Uri, isError = draft.requiresWorkspaceAddress,
                supportingText = if (draft.requiresWorkspaceAddress) stringResource(R.string.voice_asr_workspace_hint) else null)
        },
        path = { EditorTextField(stringResource(R.string.voice_detail_path), draft.path, onPathChange) },
        keyField = {
            EditorTextField(stringResource(R.string.voice_create_api_key), draft.apiKey, onApiKeyChange,
                keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation())
        },
    )
}

// 协议专属的朗读风格、播放方式与音频格式。
@Composable
private fun TtsOnlyFields(
    draft: VoiceProfile,
    onInstructionChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onPlaybackModeChange: (TtsPlaybackMode) -> Unit,
) {

    // 只向有风格通道的协议开放此字段。
    if (draft.protocol.supportsInstruction) {
        EditorTextField(
            label = stringResource(R.string.voice_tts_instruction),
            value = draft.instruction,
            onValueChange = onInstructionChange,
            minLines = 3,
            supportingText = stringResource(if (draft.protocol == VoiceProtocol.Gemini) R.string.voice_gemini_style else R.string.voice_tts_instruction_hint),
        )
    }

    if (draft.protocol.streamingPcm != null) {
        TtsPlaybackModeField(draft.ttsPlaybackMode, onPlaybackModeChange)
    }
    TtsFormatField(draft, onFormatChange)
}

@Composable
private fun TtsFormatField(draft: VoiceProfile, onFormatChange: (String) -> Unit) {
    var showFormats by remember { mutableStateOf(false) }
    if (draft.protocol.fixedTtsFormat || draft.streamingTtsFormat != null) {
        ReadOnlyFieldRow(
            label = stringResource(R.string.voice_tts_format),
            value = if (draft.streamingTtsFormat == null) draft.effectiveTtsFormat.uppercase() else "PCM16",
        )
    } else {
        ReadOnlyFieldRow(
            label = stringResource(R.string.voice_tts_format),
            value = draft.effectiveTtsFormat.uppercase(),
            onClick = { showFormats = true },
        )
    }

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

@Composable
private fun TtsVoiceField(draft: VoiceProfile, onVoiceChange: (String) -> Unit) {
    val choices = draft.protocol.voiceChoices
    val label = stringResource(R.string.voice_tts_voice)
    if (choices.isEmpty()) {
        EditorTextField(
            label = label,
            value = draft.voice,
            onValueChange = onVoiceChange,
            isError = draft.protocol.requiresVoice && draft.effectiveVoice.isBlank(),
        )
        return
    }
    var showVoices by remember { mutableStateOf(false) }
    ReadOnlyFieldRow(
        label = label,
        value = choices[draft.effectiveVoice] ?: draft.effectiveVoice,
        onClick = { showVoices = true },
    )
    if (showVoices) {
        SingleOptionPickerDialog(
            title = label,
            options = choices.map { (id, name) -> OptionPickerItem(id = id, label = name) },
            selectedId = draft.effectiveVoice,
            onSelect = onVoiceChange,
            onDismiss = { showVoices = false },
        )
    }
}
