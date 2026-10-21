package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.feature.provider.R
import com.mine.minechat.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SegmentedMultiChoiceRow
import com.mine.minechat.core.designsystem.component.abilityLabel
import com.mine.minechat.core.designsystem.component.modalityLabel
import com.mine.minechat.core.designsystem.component.modelTypeLabel
import com.mine.minechat.core.designsystem.theme.Dimens

/**
 * 新增/编辑模型弹层：单页扁平表单（无 Tab），字段顺序 = 模型 ID → 显示名称 → 类型 →
 * （CHAT）上下文窗口 → 输入模态 → 输出模态 → 能力。
 * [isEdit] 时模型 ID 锁定只读。
 */
@Composable
fun ModelFormSheet(
    title: String,
    initial: ModelInfo,
    isEdit: Boolean,
    onConfirm: (ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.95f)
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageSideInset),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            ModelSettingsForm(
                model = draft,
                isEdit = isEdit,
                onChange = { draft = it },
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.spacingL),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.provider_create_cancel))
                }
                TextButton(
                    enabled = draft.wireId.isNotBlank() && draft.name.isNotBlank(),
                    onClick = { onConfirm(draft) },
                ) {
                    Text(stringResource(if (isEdit) R.string.model_confirm else R.string.provider_add))
                }
            }
        }
    }
}

/** 单页扁平表单（对齐 MR 基本设置，取消三栏 Tab）。
 *  2026-09-26 ④ A批拆包：CHAT 条件下的三组选择器内聚拆出 [ChatModelSelectors]。 */
@Composable
private fun ModelSettingsForm(
    model: ModelInfo,
    isEdit: Boolean,
    onChange: (ModelInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        // 模型 ID = wire 名（"gpt-4o"，进请求体）：编辑时锁定只读（readOnly 可选中复制）；两框走公共 EditorTextField 统一皮肤
        EditorTextField(
            label = stringResource(R.string.model_id_label),
            value = model.wireId,
            onValueChange = { onChange(model.copy(wireId = it)) },
            placeholder = stringResource(R.string.model_id_placeholder),
            readOnly = isEdit,
        )
        EditorTextField(
            label = stringResource(R.string.model_display_name_label),
            value = model.name,
            onValueChange = { onChange(model.copy(name = it)) },
            placeholder = stringResource(R.string.model_display_name_placeholder),
        )
        ModelTypeSelector(model = model, onChange = onChange)
        // 模态/能力仅聊天模型有意义（嵌入/图像/重排不消费），2026-09-26 ④ A批拆包整块内聚拆出
        if (model.type == ModelType.CHAT) {
            ChatModelSelectors(model = model, onChange = onChange)
        }
    }
}

/** 聊天模型专属选择器组：上下文窗口 / 输入模态 / 输出模态 / 能力（2026-09-26 ④ A批拆包自 ModelSettingsForm）。 */
@Composable
private fun ChatModelSelectors(
    model: ModelInfo,
    onChange: (ModelInfo) -> Unit,
) {
    // 模型级上下文窗口（见 design/docs/上下文压缩实现.md）：纯数字，只收数字字符；
    // 空串 ⇒ 0 = 未手填（消费侧按默认 262000；回显同一口径：0 显空而非 "0"，否则删不掉最后一位）。
    // 溢出（toIntOrNull 为 null）同样落 0 —— 不设上限校验，用户手填的窗口值不猜不夹。
    EditorTextField(
        label = stringResource(R.string.model_context_tokens_label),
        value = if (model.contextTokens > 0) model.contextTokens.toString() else "",
        onValueChange = { input ->
            onChange(model.copy(contextTokens = input.filter { it.isDigit() }.toIntOrNull() ?: 0))
        },
        placeholder = stringResource(R.string.model_context_tokens_placeholder, DEFAULT_CONTEXT_TOKENS),
        keyboardType = KeyboardType.Number,
    )
    ModalitySelector(
        title = stringResource(R.string.model_input_modality_label),
        selected = model.inputModalities,
        onToggle = { modality, checked ->
            onChange(
                model.copy(
                    inputModalities = if (checked) model.inputModalities + modality else model.inputModalities - modality,
                ),
            )
        },
    )
    ModalitySelector(
        title = stringResource(R.string.model_output_modality_label),
        selected = model.outputModalities,
        onToggle = { modality, checked ->
            onChange(
                model.copy(
                    outputModalities = if (checked) model.outputModalities + modality else model.outputModalities - modality,
                ),
            )
        },
    )
    AbilitySelector(
        title = stringResource(R.string.model_ability_label),
        selected = model.abilities,
        onToggle = { ability, checked ->
            onChange(
                model.copy(
                    abilities = if (checked) model.abilities + ability else model.abilities - ability,
                ),
            )
        },
    )
}

/** 类型单选分段（聊天 / 嵌入 / 图像 / 重排）。 */
@Composable
private fun ModelTypeSelector(
    model: ModelInfo,
    onChange: (ModelInfo) -> Unit,
) {
    SectionLabel(stringResource(R.string.model_type_label))
    SegmentedChoiceRow(
        options = ModelType.entries,
        selected = model.type,
        onSelect = { onChange(model.copy(type = it)) },
        label = { modelTypeLabel(it) },
    )
}

/** 模态多选分段（文本 / 图像）。 */
@Composable
private fun ModalitySelector(
    title: String,
    selected: Set<Modality>,
    onToggle: (Modality, Boolean) -> Unit,
) {
    SectionLabel(title)
    SegmentedMultiChoiceRow(
        options = Modality.entries,
        selected = selected,
        onToggle = onToggle,
        label = { modalityLabel(it) },
    )
}

/** 能力多选分段（工具 / 推理）。 */
@Composable
private fun AbilitySelector(
    title: String,
    selected: Set<ModelAbility>,
    onToggle: (ModelAbility, Boolean) -> Unit,
) {
    SectionLabel(title)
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