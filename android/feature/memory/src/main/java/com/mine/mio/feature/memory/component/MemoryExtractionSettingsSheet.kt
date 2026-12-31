package com.mine.mio.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.rememberModelBinding
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.memory.MemoryExtractionSettingsUiState
import com.mine.mio.feature.memory.R
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioSpacing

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

    MioModalBottomSheet(onDismissRequest = onDismiss) {
        MemoryExtractionSettingsBody(
            state = state,
            onAutoExtractToggle = onAutoExtractToggle,
            onModelSelect = onModelSelect,
            onOpenPresetPicker = { showPresetPicker = true },
            onPresetClear = { onPresetSelect("") },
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
        )
    }
}

@Composable
private fun MemoryExtractionSettingsBody(
    state: MemoryExtractionSettingsUiState,
    onAutoExtractToggle: (Boolean) -> Unit,
    onModelSelect: (String) -> Unit,
    onOpenPresetPicker: () -> Unit,
    onPresetClear: () -> Unit,
) {
    val extractModel = rememberModelBinding(
        title = stringResource(R.string.memory_extract_model),
        selectedId = state.modelId,
        models = state.chatModels,
        onSelect = onModelSelect,
        noneText = stringResource(R.string.memory_extract_model_follow),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.mioSpacing.l)
            .padding(bottom = MaterialTheme.mioSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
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
                    MioSwitch(
                        checked = state.autoExtract,
                        onCheckedChange = onAutoExtractToggle,
                    )
                },
            )
            extractModel()
            item(
                onClick = onOpenPresetPicker,
                onLongClick = if (state.presetId.isNotBlank()) onPresetClear else null,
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
            onPresetClear = {},
        )
    }
}
