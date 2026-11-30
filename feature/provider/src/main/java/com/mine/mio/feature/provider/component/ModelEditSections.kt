package com.mine.mio.feature.provider.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.SegmentedMultiChoiceRow
import com.mine.mio.core.designsystem.component.modalityLabel
import com.mine.mio.core.designsystem.component.modelTypeLabel
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.nativeWebSearch
import com.mine.mio.core.model.nativeWebSearchEnabled
import com.mine.mio.core.model.withNativeWebSearchEnabled
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.VideoInputFormat
import com.mine.mio.core.model.VideoInputMode
import com.mine.mio.core.model.availableVideoInputFormat
import com.mine.mio.core.model.resolveVideoInput
import com.mine.mio.core.model.videoInputMode
import com.mine.mio.core.model.withVideoInputMode
import com.mine.mio.core.model.SAMPLING_TEMPERATURE_MAX
import com.mine.mio.core.model.SAMPLING_TEMPERATURE_MIN
import com.mine.mio.core.model.SAMPLING_TOP_P_MAX
import com.mine.mio.core.model.SAMPLING_TOP_P_MIN
import com.mine.mio.feature.provider.ModelEditUiState
import com.mine.mio.feature.provider.R

private val CopyIconSize = 20.dp

// 模型编辑页表单体：基本区 + CHAT 专属参数区；类型始终可改，编辑态 ID 只读（灰态 + 可横滑 + 一键复制）。
@Composable
internal fun ModelEditContent(
    state: ModelEditUiState,
    onWireIdChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
    modifier: Modifier = Modifier,
    onImageUrlsChange: (Boolean) -> Unit = {},
) {
    val model = state.draft
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        SectionLabel(stringResource(R.string.model_section_basic))
        // 模型 ID 与显示名一律不给示例（用户令：不允许举例模型——报什么名就填什么名）
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            ModelIdField(
                wireId = model.wireId,
                locked = state.isEdit,
                onWireIdChange = onWireIdChange,
            )
            EditorTextField(
                label = stringResource(R.string.model_display_name_label),
                value = model.name,
                onValueChange = onNameChange,
            )
        }
        ModelTypeSelector(
            model = model,
            providerKind = state.providerKind,
            onDraftChange = onDraftChange,
        )
        if (model.type == ModelType.CHAT) {
            SectionLabel(stringResource(R.string.model_section_chat))
            // 数值参数组内紧挨 8dp，区块之间保持 16dp
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                ContextTokensField(model = model, onDraftChange = onDraftChange)
                SamplingFields(model = model, onDraftChange = onDraftChange)
                MaxOutputTokensField(model, onDraftChange)
            }
            ModalitySelector(
                title = stringResource(R.string.model_input_modality_label),
                selected = model.inputModalities,
                onToggle = { modality, checked ->
                    onDraftChange {
                        it.copy(
                            inputModalities = if (checked) it.inputModalities + modality
                            else it.inputModalities - modality,
                        )
                    }
                },
            )
            if (state.canUseImageUrls) {
                ImageInputSelector(state.useImageUrls, onImageUrlsChange)
            }
            state.provider?.let { provider ->
                VideoInputSelector(provider, model, onDraftChange)
                provider.nativeWebSearch(model.wireId)?.let { search ->
                    PlainToggleRow(
                        label = stringResource(R.string.model_native_web_search, search.label),
                        checked = model.nativeWebSearchEnabled,
                        onCheckedChange = { enabled -> onDraftChange { it.withNativeWebSearchEnabled(enabled) } },
                    )
                }
            }
        }
    }
}

// 模型 ID 输入行：编辑态不可更改（灰态只读 + 支持左右滑动查看 + 右侧一键复制）
@Composable
private fun ModelIdField(
    wireId: String,
    locked: Boolean,
    onWireIdChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.model_id_copied)
    EditorTextField(
        label = stringResource(R.string.model_id_label),
        value = wireId,
        onValueChange = onWireIdChange,
        readOnly = locked,
        trailingIcon = if (locked && wireId.isNotBlank()) {
            {
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("model_id", wireId))
                        snackbar.show(copiedTip, AppSnackbarType.Success)
                    },
                ) {
                    Icon(
                        imageVector = AppIcons.Chat_CopyOutline,
                        contentDescription = stringResource(R.string.model_id_copy),
                        modifier = Modifier.size(CopyIconSize),
                    )
                }
            }
        } else null,
    )
}

@Composable
private fun ImageInputSelector(useUrl: Boolean, onSelect: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(stringResource(R.string.model_image_input_mode))
        SegmentedChoiceRow(
            options = listOf(false, true),
            selected = useUrl,
            onSelect = onSelect,
            label = {
                stringResource(if (it) R.string.model_image_input_url else R.string.model_image_input_base64)
            },
        )
        if (useUrl) {
            HintText(stringResource(R.string.model_send_image_urls_summary))
        }
    }
}

// 上下文窗口：纯数字，空串 = 未手填（回显 0 显示空）。
@Composable
private fun ContextTokensField(
    model: ModelInfo,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
) {
    EditorTextField(
        label = stringResource(R.string.model_context_tokens_label),
        value = if (model.contextTokens > 0) model.contextTokens.toString() else "",
        onValueChange = { input ->
            onDraftChange { it.copy(contextTokens = input.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0) }
        },
        placeholder = stringResource(R.string.model_context_tokens_placeholder, DEFAULT_CONTEXT_TOKENS),
        keyboardType = KeyboardType.Number,
    )
}

@Composable
private fun MaxOutputTokensField(model: ModelInfo, onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit) {
    EditorTextField(
        label = stringResource(R.string.model_max_output_tokens_label),
        value = model.maxOutputTokens?.toString().orEmpty(),
        onValueChange = { input ->
            if (input.isEmpty()) onDraftChange { it.copy(maxOutputTokens = null) }
            else input.toIntOrNull()?.takeIf { it > 0 }?.let { value ->
                onDraftChange { it.copy(maxOutputTokens = value) }
            }
        },
        placeholder = stringResource(R.string.model_sampling_placeholder),
        keyboardType = KeyboardType.Number,
    )
}

// 模型级采样双件：小数输入，留空 = 关闭（不进请求体）；越界红框提示区间（两键量程不同，各自校验）。
// supportingText 必须传 null（不是空串）——M3 只要非 null 就保留支持文本插槽，空串会白撑一段底部空白，
// 导致「温度→Top P」的视觉间距大于「上下文窗口→温度」。
@Composable
private fun SamplingFields(
    model: ModelInfo,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
) {
    val rangeError = stringResource(R.string.model_sampling_out_of_range)
    val temperatureError = inputError(model.temperature, SAMPLING_TEMPERATURE_MIN..SAMPLING_TEMPERATURE_MAX, rangeError)
    EditorTextField(
        label = stringResource(R.string.model_temperature_label),
        value = model.temperature?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "",
        onValueChange = { input ->
            onDraftChange { it.copy(temperature = input.filterDecimal()) }
        },
        placeholder = stringResource(R.string.model_sampling_placeholder),
        keyboardType = KeyboardType.Decimal,
        isError = temperatureError != null,
        supportingText = temperatureError,
    )
    val topPError = inputError(model.topP, SAMPLING_TOP_P_MIN..SAMPLING_TOP_P_MAX, rangeError)
    EditorTextField(
        label = stringResource(R.string.model_top_p_label),
        value = model.topP?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "",
        onValueChange = { input ->
            onDraftChange { it.copy(topP = input.filterDecimal()) }
        },
        placeholder = stringResource(R.string.model_sampling_placeholder),
        keyboardType = KeyboardType.Decimal,
        isError = topPError != null,
        supportingText = topPError,
    )
}

// 只放行数字与小数点；解析失败 = null = 关闭（草稿值即库值，非法态不阻断输入只标红）
private fun String.filterDecimal(): Float? = filter { it.isDigit() || it == '.' }.takeIf { it.isNotBlank() }?.toFloatOrNull()

// 越界报错：值在场但超出量程 = 红框；null/合法 = 无提示
private fun inputError(value: Float?, range: ClosedFloatingPointRange<Float>, rangeError: String): String? {
    if (value == null) return null
    return if (value in range) null else rangeError
}

// 类型单选：候选集由提供商种类决定。
@Composable
private fun ModelTypeSelector(
    model: ModelInfo,
    providerKind: ProviderKind,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(stringResource(R.string.model_type_label))
        SegmentedChoiceRow(
            options = providerKind.modelTypes(),
            selected = model.type,
            onSelect = { type -> onDraftChange { it.copy(type = type) } },
            label = { modelTypeLabel(it) },
        )
    }
}

// 输入模态多选（文本 / 图像）。
@Composable
private fun ModalitySelector(
    title: String,
    selected: Set<Modality>,
    onToggle: (Modality, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(title)
        SegmentedMultiChoiceRow(
            // AUDIO 仅语音页使用，聊天模型编辑不暴露
            options = listOf(Modality.TEXT, Modality.IMAGE),
            selected = selected,
            onToggle = onToggle,
            label = { modalityLabel(it) },
        )
    }
}

@Composable
private fun VideoInputSelector(
    provider: Provider,
    model: ModelInfo,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
) {
    val format = provider.availableVideoInputFormat() ?: return
    val selected = model.videoInputMode(provider)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(stringResource(R.string.model_video_input))
        SegmentedChoiceRow(
            options = VideoInputMode.entries,
            selected = selected,
            onSelect = { mode ->
                if (mode != selected) onDraftChange { it.withVideoInputMode(provider, mode) }
            },
            label = { mode ->
                stringResource(when (mode) {
                    VideoInputMode.Auto -> R.string.model_video_auto
                    VideoInputMode.Disabled -> R.string.model_video_off
                    VideoInputMode.Enabled -> when (format) {
                        VideoInputFormat.ChatVideoUrl -> R.string.model_video_url
                        VideoInputFormat.GeminiInline -> R.string.model_video_inline
                    }
                })
            },
        )
        if (selected == VideoInputMode.Auto) {
            val status = if (provider.resolveVideoInput(model) != null) R.string.model_video_auto_supported
            else R.string.model_video_auto_unknown
            HintText(stringResource(status))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.textColors.secondary,
    )
}

@Composable
private fun HintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.textColors.tertiary,
    )
}
