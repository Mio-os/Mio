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
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceDetailUiState

/**
 * 单条语音云配置的**配置页**（与提供商配置页同构）。
 *
 * ## 与提供商配置页同构
 *
 * 顶部一行**协议只读行**（[ReadOnlyFieldRow]，创建即定型，与提供商 API 格式同口径）+
 * 一组公共 [EditorTextField]（名称 / 模型 / 服务地址 / 端点路径 / API 密钥）+ TTS 专属三项。
 * **不再有**：类型行（页签已决定方向，重复）、只读「服务地址」卡 + 「自定义服务地址」输入框
 * 的两处重复（服务地址只有一个输入框，创建时按协议自动填好）、点按循环切换的伪交互。
 *
 * ## 字段按方向分家
 *
 * TTS 有「音色 / 音频格式 / 分段上限」，ASR 没有——按 [VoiceProfile.kind] 决定渲染哪几行。
 *
 * ## 没有保存按钮
 *
 * 每改一次即落库（见 `VoiceDetailViewModel` KDoc）。顶栏标题取 `savedName`，
 * 打字过程中标题不跟着每键变。
 */
@Composable
internal fun VoiceDetailContent(
    state: VoiceDetailUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onVoiceChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    val draft = state.draft
    // 空态（找不到配置）要双轴居中 ⇒ 必须有界高度，故关掉骨架滚动（见下方 contentScrollable 注释）
    val showEmptyState = state.loaded && state.notFound

    SettingsPage(
        title = state.savedName.ifBlank { stringResource(R.string.voice_detail_title) },
        onBack = onBack,
        /*
         * ⚠ **滚动归属必须二选一**（真机崩溃实证 2026-10-30 22:58）：
         *
         * `SettingsPage` 默认 `contentScrollable = true`，骨架内部已套 `verticalScroll`。
         * 表单若再自己套一层 ⇒ 内层滚动容器被以**无限最大高度**测量 ⇒
         * `IllegalStateException: Vertically scrollable component was measured with an
         * infinity maximum height constraints`，进页即崩。
         *
         * 故：**表单页交给骨架滚**（这里不再滚），**空态页关掉骨架滚**（双轴居中需要
         * 有界高度，否则 `fillMaxSize` 同样拿到无限约束）。
         */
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
                onBaseUrlChange = onBaseUrlChange,
                onApiKeyChange = onApiKeyChange,
                onPathChange = onPathChange,
                onFormatChange = onFormatChange,
                onMaxCharsChange = onMaxCharsChange,
            )
        }
    }
}

/** 表单主体：协议（只读）→ 名称 / 模型 → 连接三项 → 合成专属（仅 TTS）。 */
@Composable
private fun VoiceConfigForm(
    draft: VoiceProfile,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onVoiceChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    // ⚠ **不再自套 verticalScroll**：滚动由 SettingsPage 骨架承担（见调用处 contentScrollable 注释）。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        // 协议只读：创建时选定，事后不可改（换协议 = 换端点/报文，入口只留删除重建）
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

        // 服务地址：唯一一个输入框，创建时已按协议填好；清空则回落到协议默认（placeholder 可见）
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
                onFormatChange = onFormatChange,
                onMaxCharsChange = onMaxCharsChange,
            )
        }
    }
}

/** TTS 专属三项：音色 / 音频格式（弹层单选）/ 单段字符上限。 */
@Composable
private fun TtsOnlyFields(
    draft: VoiceProfile,
    onVoiceChange: (String) -> Unit,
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

    // 格式：只读值行 + 点开公共单选弹层（不再「点一行循环切换」——看不见选项、点错了也难发现）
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
