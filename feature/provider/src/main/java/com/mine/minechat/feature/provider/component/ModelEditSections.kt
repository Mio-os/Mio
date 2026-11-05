package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SegmentedMultiChoiceRow
import com.mine.minechat.core.designsystem.component.abilityLabel
import com.mine.minechat.core.designsystem.component.modalityLabel
import com.mine.minechat.core.designsystem.component.modelTypeLabel
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.feature.provider.ModelEditUiState
import com.mine.minechat.feature.provider.R

// 模型编辑页表单体：基本区 + CHAT 专属参数区；类型始终可改，编辑态 ID 只读。
@Composable
internal fun ModelEditContent(
    state: ModelEditUiState,
    onWireIdChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = state.draft
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        SectionLabel(stringResource(R.string.model_section_basic))
        EditorTextField(
            label = stringResource(R.string.model_id_label),
            value = model.wireId,
            onValueChange = onWireIdChange,
            placeholder = stringResource(R.string.model_id_placeholder),
            readOnly = state.isEdit,
        )
        EditorTextField(
            label = stringResource(R.string.model_display_name_label),
            value = model.name,
            onValueChange = onNameChange,
            placeholder = stringResource(R.string.model_display_name_placeholder),
        )
        ModelTypeSelector(
            model = model,
            providerKind = state.providerKind,
            onDraftChange = onDraftChange,
        )
        if (model.type == ModelType.CHAT) {
            SectionLabel(stringResource(R.string.model_section_chat))
            ContextTokensField(model = model, onDraftChange = onDraftChange)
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
            AbilitySelector(
                selected = model.abilities,
                onToggle = { ability, checked ->
                    onDraftChange {
                        it.copy(
                            abilities = if (checked) it.abilities + ability else it.abilities - ability,
                        )
                    }
                },
            )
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

// 类型单选：候选集由提供商种类决定。
@Composable
private fun ModelTypeSelector(
    model: ModelInfo,
    providerKind: ProviderKind,
    onDraftChange: ((ModelInfo) -> ModelInfo) -> Unit,
) {
    SectionLabel(stringResource(R.string.model_type_label))
    SegmentedChoiceRow(
        options = providerKind.modelTypes(),
        selected = model.type,
        onSelect = { type -> onDraftChange { it.copy(type = type) } },
        label = { modelTypeLabel(it) },
    )
}

// 输入模态多选（文本 / 图像）。
@Composable
private fun ModalitySelector(
    title: String,
    selected: Set<Modality>,
    onToggle: (Modality, Boolean) -> Unit,
) {
    SectionLabel(title)
    SegmentedMultiChoiceRow(
        // AUDIO 仅语音页使用，聊天模型编辑不暴露
        options = listOf(Modality.TEXT, Modality.IMAGE),
        selected = selected,
        onToggle = onToggle,
        label = { modalityLabel(it) },
    )
}

// 能力多选（工具 / 推理）。
@Composable
private fun AbilitySelector(
    selected: Set<ModelAbility>,
    onToggle: (ModelAbility, Boolean) -> Unit,
) {
    SectionLabel(stringResource(R.string.model_ability_label))
    SegmentedMultiChoiceRow(
        options = ModelAbility.entries,
        selected = selected,
        onToggle = onToggle,
        label = { abilityLabel(it) },
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
