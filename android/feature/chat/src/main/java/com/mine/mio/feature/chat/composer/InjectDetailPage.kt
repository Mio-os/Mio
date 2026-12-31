package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.configurationBindingItem
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.chat.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 会话绑定页的提示词注入分区（助手角色卡 + 预设 + 显示正则）。
@Composable
internal fun InjectDetailBody(
    config: SessionConfig?,
    assistants: List<Assistant>,
    selectedAssistantId: String,
    presets: List<TavernPreset>,
    regexScripts: List<RegexGroup>,
    onSelectAssistant: (String) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onClearRegex: () -> Unit,
) {
    var picker by remember { mutableStateOf<InjectPickerKind?>(null) }
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val defaultPresetName = stringResource(R.string.chat_prompt_mode_preset_default)

    val assistantLabel = selectedAssistantId.takeIf(String::isNotBlank)?.let { id ->
        assistants.firstOrNull { it.id == id }?.name?.ifBlank { untitled }
    }
    val effectivePresetId = config?.presetId?.ifBlank { BUILTIN_PRESET_ID } ?: BUILTIN_PRESET_ID
    val presetLabel = presets.firstOrNull { it.id == effectivePresetId }?.name?.ifBlank { untitled }
        ?: if (effectivePresetId == BUILTIN_PRESET_ID) defaultPresetName else effectivePresetId
    val regexIds = config?.regexGroupIds.orEmpty()
    val regexLabel = regexIds.joinToString("、") { id ->
        regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id
    }.ifEmpty { null }

    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(
            binding = ConfigurationBinding.Assistant,
            value = assistantLabel,
            onClick = { picker = InjectPickerKind.Assistant },
            onClear = if (selectedAssistantId.isNotBlank()) ({ onSelectAssistant("") }) else null,
        )
        configurationBindingItem(
            binding = ConfigurationBinding.Preset,
            value = presetLabel,
            onClick = { picker = InjectPickerKind.Preset },
            onClear = if (effectivePresetId != BUILTIN_PRESET_ID) ({ onSelectPreset(BUILTIN_PRESET_ID) }) else null,
        )
        configurationBindingItem(
            binding = ConfigurationBinding.Regex,
            value = regexLabel,
            onClick = { picker = InjectPickerKind.Regex },
            onClear = if (regexIds.isNotEmpty()) onClearRegex else null,
        )
    }

    picker?.let { kind ->
        InjectPickerDialogHost(
            kind = kind,
            config = config,
            assistants = assistants,
            selectedAssistantId = selectedAssistantId,
            presets = presets,
            regexScripts = regexScripts,
            onSelectAssistant = onSelectAssistant,
            onSelectPreset = onSelectPreset,
            onSelectRegex = onSelectRegex,
            onDismiss = { picker = null },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun InjectDetailBodyPreview() {
    MioTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
        ) {
            InjectDetailBody(
                config = SessionConfig(presetId = "p1"),
                assistants = listOf(Assistant(id = "a1", name = "阿澄")),
                selectedAssistantId = "a1",
                presets = listOf(TavernPreset(id = "p1", name = "默认预设")),
                regexScripts = emptyList(),
                onSelectAssistant = {},
                onSelectPreset = {},
                onSelectRegex = {},
                onClearRegex = {},
            )
        }
    }
}
