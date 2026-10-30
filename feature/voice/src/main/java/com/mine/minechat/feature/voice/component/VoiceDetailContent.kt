package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceDetailUiState

/**
 * 单条语音云配置的**配置页**（用户令：新建只填名称，进来这里才填其余字段）。
 *
 * ## 字段按方向分家
 *
 * TTS 有「音色 / 格式 / 分段上限」，ASR 没有——按 [VoiceProfile.kind] 决定渲染哪几行，
 * 而不是把全部字段都摆出来让 ASR 页面出现一堆无意义输入框。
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
    onProtocolChange: (VoiceProtocol) -> Unit,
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
            else -> DetailForm(
                draft = draft,
                onNameChange = onNameChange,
                onModelChange = onModelChange,
                onVoiceChange = onVoiceChange,
                onBaseUrlChange = onBaseUrlChange,
                onApiKeyChange = onApiKeyChange,
                onPathChange = onPathChange,
                onFormatChange = onFormatChange,
                onMaxCharsChange = onMaxCharsChange,
                onProtocolChange = onProtocolChange,
            )
        }
    }
}

/** 表单主体：基本 → 连接 → 合成专属（仅 TTS）。 */
@Composable
private fun DetailForm(
    draft: VoiceProfile,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onVoiceChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
    onProtocolChange: (VoiceProtocol) -> Unit,
) {
    // ⚠ **不再自套 verticalScroll**：滚动由 SettingsPage 骨架承担（见调用处 contentScrollable 注释）。
    // 双层滚动会让内层被以无限最大高度测量 ⇒ 进页即崩。
    Column(
        modifier = Modifier
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        CardGroup(title = { Text(stringResource(R.string.voice_detail_section_basic)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.voice_detail_kind)) },
                supportingContent = {
                    Text(
                        if (draft.kind == VoiceKind.TTS) {
                            stringResource(R.string.voice_tts_section)
                        } else {
                            stringResource(R.string.voice_asr_section)
                        },
                    )
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.voice_detail_protocol)) },
                supportingContent = { Text(draft.protocol.label) },
                trailingContent = {
                    Text(
                        text = stringResource(R.string.voice_detail_tap_cycle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                },
                onClick = {
                    // 只在**该方向可用**的协议间循环：小米没有 TTS，别让 TTS 配到它
                    val usable = VoiceProtocol.entries.filter { it.supports(draft.kind) }
                    val idx = usable.indexOf(draft.protocol)
                    onProtocolChange(usable[(idx + 1).mod(usable.size)])
                },
            )
        }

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

        CardGroup(title = { Text(stringResource(R.string.voice_detail_section_conn)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.voice_detail_base_url)) },
                supportingContent = { Text(draft.effectiveBaseUrl) },
            )
        }

        EditorTextField(
            label = stringResource(R.string.voice_detail_base_url_edit),
            value = draft.baseUrl,
            onValueChange = onBaseUrlChange,
            placeholder = VoiceProfile.defaultBaseUrl(draft.kind),
        )

        EditorTextField(
            label = stringResource(R.string.voice_detail_path),
            value = draft.path,
            onValueChange = onPathChange,
            placeholder = VoiceProfile.defaultPath(draft.kind),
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

/** TTS 专属三项：音色 / 格式 / 分段上限。 */
@Composable
private fun TtsOnlyFields(
    draft: VoiceProfile,
    onVoiceChange: (String) -> Unit,
    onFormatChange: (String) -> Unit,
    onMaxCharsChange: (String) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.voice_tts_output)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.voice_tts_format)) },
            supportingContent = { Text(draft.format.uppercase()) },
            trailingContent = {
                // 格式用一行小胶囊循环切换（常见六种，点一次换下一个）——
                // 比再开一个弹层轻，且这个字段改的频率极低。
                Text(
                    text = stringResource(R.string.voice_detail_tap_cycle),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
            onClick = {
                val idx = VoiceFormats.indexOf(draft.format)
                onFormatChange(VoiceFormats[(idx + 1).mod(VoiceFormats.size)])
            },
        )
    }

    EditorTextField(
        label = stringResource(R.string.voice_tts_voice),
        value = draft.voice,
        onValueChange = onVoiceChange,
        placeholder = stringResource(R.string.voice_tts_voice_placeholder),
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
}
