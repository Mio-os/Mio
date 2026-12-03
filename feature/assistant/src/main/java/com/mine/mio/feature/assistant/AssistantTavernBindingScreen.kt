package com.mine.mio.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.configurationBindingItem
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.assistant.component.BindingKind
import com.mine.mio.feature.assistant.component.TavernBindingPickerDialogs
import org.koin.androidx.compose.koinViewModel

@Composable
fun AssistantTavernBindingScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantTavernBindingViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    resourceBindings: @Composable (
        Assistant?, (String) -> Unit, (String) -> Unit, (String) -> Unit, (String) -> Unit, (String) -> Unit, (String) -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val regexScripts by viewModel.regexScripts.collectAsStateWithLifecycle()
    var pickerFor by remember { mutableStateOf<BindingKind?>(null) }

    val a = assistant
    val untitled = stringResource(R.string.assistant_binding_untitled)
    val boundPresetId = a?.presetId?.takeIf { it.isNotBlank() }
    val boundRegexIds = a?.regexGroupIds.orEmpty()

    AssistantTavernBindingContent(
        presetName = boundPresetId?.let { id -> presets.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id },
        regexName = boundRegexIds.joinToString("、") { id -> regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id }.ifEmpty { null },
        onBack = onBack,
        onPresetClick = { pickerFor = BindingKind.PRESET },
        onRegexClick = { pickerFor = BindingKind.REGEX },
        onPresetLongClick = viewModel::onPresetClear,
        onRegexLongClick = viewModel::onRegexClear,
        resourceBindings = {
            resourceBindings(
                a, viewModel::onKnowledgeBaseSelect, viewModel::onWorkspaceSelect, viewModel::onImageModelSelect,
                viewModel::onCompressModelSelect, viewModel::onAdvancedImageSelect, viewModel::onVideoSelect,
            )
        },
    )

    TavernBindingPickerDialogs(
        pickerFor = pickerFor,
        presetOptions = { presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) } },
        regexOptions = { regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) } },
        boundPresetId = boundPresetId,
        boundRegexIds = boundRegexIds,
        onSelectPreset = viewModel::onPresetSelect,
        onSelectRegex = viewModel::onRegexSelect,
        onDismiss = { pickerFor = null },
    )
}

@Composable
private fun AssistantTavernBindingContent(
    presetName: String?,
    regexName: String?,
    onBack: () -> Unit,
    onPresetClick: () -> Unit,
    onRegexClick: () -> Unit,
    onPresetLongClick: () -> Unit,
    onRegexLongClick: () -> Unit,
    resourceBindings: @Composable () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.assistant_tavern_binding),
        onBack = onBack,
    ) {
        AssistantPromptBindings(
            presetName = presetName,
            regexName = regexName,
            onPresetClick = onPresetClick,
            onRegexClick = onRegexClick,
            onPresetLongClick = onPresetLongClick,
            onRegexLongClick = onRegexLongClick,
        )
        resourceBindings()
    }
}

@Composable
private fun AssistantPromptBindings(
    presetName: String?,
    regexName: String?,
    onPresetClick: () -> Unit,
    onRegexClick: () -> Unit,
    onPresetLongClick: () -> Unit,
    onRegexLongClick: () -> Unit,
) {
    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(
            ConfigurationBinding.Preset,
            presetName,
            onPresetClick,
            onPresetLongClick.takeIf { presetName != null },
        )
        configurationBindingItem(
            ConfigurationBinding.Regex,
            regexName,
            onRegexClick,
            onRegexLongClick.takeIf { regexName != null },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantPromptBindingsPreview() {
    MioTheme {
        AssistantPromptBindings("默认预设", null, {}, {}, {}, {})
    }
}
