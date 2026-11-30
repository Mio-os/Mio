package com.mine.mio.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ModelCapsule
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.memory.MemoryExtractionSettingsUiState
import com.mine.mio.feature.memory.R

// 记忆自动提取配置弹层（全局 / 助手 / 会话三域共用）：开关 + 提取模型 + 提取预设。
@Composable
internal fun MemoryExtractionSettingsSheet(
    state: MemoryExtractionSettingsUiState,
    onAutoExtractToggle: (Boolean) -> Unit,
    onModelSelect: (String) -> Unit,
    onPresetSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showPresetPicker by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        MemoryExtractionSettingsBody(
            state = state,
            onAutoExtractToggle = onAutoExtractToggle,
            onModelSelect = onModelSelect,
            onOpenPresetPicker = { showPresetPicker = true },
        )
    }

    if (showPresetPicker) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.memory_extract_preset),
            options = remember(state.presets) {
                state.presets.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) }
            },
            selectedId = state.presetId,
            onSelect = onPresetSelect,
            onDismiss = { showPresetPicker = false },
            emptyMessage = stringResource(R.string.memory_extract_empty),
        )
    }
}

@Composable
private fun MemoryExtractionSettingsBody(
    state: MemoryExtractionSettingsUiState,
    onAutoExtractToggle: (Boolean) -> Unit,
    onModelSelect: (String) -> Unit,
    onOpenPresetPicker: () -> Unit,
) {
    var showModelMenu by remember { mutableStateOf(false) }
    val followChatModel = stringResource(R.string.memory_extract_model_follow)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingL)
            .padding(bottom = Dimens.spacingXl),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Text(
            text = stringResource(R.string.memory_extract_title),
            style = MaterialTheme.typography.titleMedium,
        )
        CardGroup {
            item(
                onClick = { onAutoExtractToggle(!state.autoExtract) },
                headlineContent = { Text(stringResource(R.string.memory_extract_auto)) },
                trailingContent = {
                    Switch(
                        checked = state.autoExtract,
                        onCheckedChange = onAutoExtractToggle,
                    )
                },
            )
            item(
                onClick = { showModelMenu = !showModelMenu },
                headlineContent = {
                    AppPopover(expanded = showModelMenu, onDismiss = { showModelMenu = false }) {
                        Text(stringResource(R.string.memory_extract_model))
                        ModelSelectMenu(
                            models = state.chatModels,
                            currentModelId = state.modelId,
                            onSelect = { onModelSelect(it); showModelMenu = false },
                            onDismissRequest = { showModelMenu = false },
                            expanded = showModelMenu,
                            onDeselect = { onModelSelect(""); showModelMenu = false },
                        )
                    }
                },
                supportingContent = {
                    ModelCapsule(modelName = state.modelName, noneText = followChatModel)
                },
            )
            item(
                onClick = onOpenPresetPicker,
                headlineContent = { Text(stringResource(R.string.memory_extract_preset)) },
                trailingContent = {
                    ValuePill(
                        text = state.presetName ?: stringResource(R.string.memory_extract_preset_none),
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MemoryExtractionSettingsPreview() {
    MioTheme {
        MemoryExtractionSettingsBody(
            state = MemoryExtractionSettingsUiState(
                autoExtract = false,
                presetName = "整理记忆",
            ),
            onAutoExtractToggle = {},
            onModelSelect = {},
            onOpenPresetPicker = {},
        )
    }
}
