package com.mine.minechat.feature.flow.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.configurationBindingItem
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

@Composable
internal fun FlowPresetField(presetId: String, presets: List<TavernPreset>, onSelect: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.flow_preset_untitled)
    val boundName = presetId.takeIf(String::isNotBlank)?.let { id ->
        presets.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id
    }
    CardGroup {
        configurationBindingItem(
            binding = ConfigurationBinding.Preset,
            value = boundName,
            onClick = { opened = true },
            onClear = if (presetId.isNotBlank()) ({ onSelect("") }) else null,
            noneText = { stringResource(R.string.flow_preset_session) },
        )
    }
    if (opened) SingleOptionPickerDialog(
        title = stringResource(R.string.flow_pick_preset),
        options = presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
        selectedId = presetId.takeIf(String::isNotBlank),
        onSelect = onSelect,
        onDismiss = { opened = false },
        emptyMessage = stringResource(R.string.flow_preset_empty),
    )
}

@Preview
@Composable
private fun FlowPresetFieldPreview() { MineChatTheme { FlowPresetField("", emptyList(), {}) } }
