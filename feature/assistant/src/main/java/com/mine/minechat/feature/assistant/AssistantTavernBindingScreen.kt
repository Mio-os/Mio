package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.model.Assistant
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.configurationBindingItem
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.assistant.component.BindingKind
import com.mine.minechat.feature.assistant.component.TavernBindingClearDialog
import com.mine.minechat.feature.assistant.component.TavernBindingPickerDialogs
import org.koin.androidx.compose.koinViewModel

// 助手绑定页按用途展示提示词、调用和 Agent 资源。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun AssistantTavernBindingScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantTavernBindingViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    resourceBindings: @Composable (
        Assistant?, (String) -> Unit, (String) -> Unit, (String) -> Unit, (String) -> Unit, (String) -> Unit,
    ) -> Unit = { _, _, _, _, _, _ -> },
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val worldBooks by viewModel.worldBooks.collectAsStateWithLifecycle()
    val regexScripts by viewModel.regexScripts.collectAsStateWithLifecycle()
    var pickerFor by remember { mutableStateOf<BindingKind?>(null) }
    var clearFor by remember { mutableStateOf<BindingKind?>(null) }

    val a = assistant
    val untitled = stringResource(R.string.assistant_binding_untitled)
    val boundPresetId = a?.presetId?.takeIf { it.isNotBlank() }
    val boundBookIds = a?.worldBookGroupIds.orEmpty()
    val boundRegexIds = a?.regexGroupIds.orEmpty()

    AssistantTavernBindingContent(
        presetName = presets.firstOrNull { it.id == boundPresetId }?.name?.ifBlank { untitled },
        worldBookName = boundBookIds.joinToString("、") { id -> worldBooks.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id }.ifEmpty { null },
        regexName = boundRegexIds.joinToString("、") { id -> regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id }.ifEmpty { null },
        onBack = onBack,
        onPresetClick = { pickerFor = BindingKind.PRESET },
        onWorldBookClick = { pickerFor = BindingKind.WORLD_BOOK },
        onRegexClick = { pickerFor = BindingKind.REGEX },
        onPresetLongClick = { clearFor = BindingKind.PRESET },
        onWorldBookLongClick = { clearFor = BindingKind.WORLD_BOOK },
        onRegexLongClick = { clearFor = BindingKind.REGEX },
        resourceBindings = {
            resourceBindings(
                a, viewModel::onKnowledgeBaseSelect, viewModel::onWorkspaceSelect, viewModel::onImageModelSelect,
                viewModel::onCompressModelSelect, viewModel::onFlowSelect,
            )
        },
    )

    TavernBindingPickerDialogs(
        pickerFor = pickerFor,
        presetOptions = presets.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        worldBookOptions = worldBooks.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        regexOptions = regexScripts.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        boundPresetId = boundPresetId, boundBookIds = boundBookIds, boundRegexIds = boundRegexIds,
        onSelectPreset = viewModel::onPresetSelect, onSelectWorldBook = viewModel::onWorldBookSelect,
        onSelectRegex = viewModel::onRegexSelect, onDismiss = { pickerFor = null },
    )
    // 长按解绑确认弹窗
    TavernBindingClearDialog(
        kind = clearFor,
        onClearPreset = viewModel::onPresetClear, onClearWorldBook = viewModel::onWorldBookClear,
        onClearRegex = viewModel::onRegexClear, onDismiss = { clearFor = null },
    )
}

@Composable
private fun AssistantTavernBindingContent(
    presetName: String?,
    worldBookName: String?,
    regexName: String?,
    onBack: () -> Unit,
    onPresetClick: () -> Unit,
    onWorldBookClick: () -> Unit,
    onRegexClick: () -> Unit,
    onPresetLongClick: () -> Unit,
    onWorldBookLongClick: () -> Unit,
    onRegexLongClick: () -> Unit,
    resourceBindings: @Composable () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.assistant_tavern_binding),
        onBack = onBack,
    ) {
        AssistantPromptBindings(presetName, worldBookName, regexName,
            onPresetClick, onWorldBookClick, onRegexClick, onPresetLongClick, onWorldBookLongClick, onRegexLongClick)
        resourceBindings()
    }
}


@Composable
private fun AssistantPromptBindings(
    presetName: String?,
    worldBookName: String?,
    regexName: String?,
    onPresetClick: () -> Unit,
    onWorldBookClick: () -> Unit,
    onRegexClick: () -> Unit,
    onPresetLongClick: () -> Unit,
    onWorldBookLongClick: () -> Unit,
    onRegexLongClick: () -> Unit,
) {
    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(ConfigurationBinding.Preset, presetName, onPresetClick,
            onPresetLongClick.takeIf { presetName != null })
        configurationBindingItem(ConfigurationBinding.WorldBook, worldBookName, onWorldBookClick,
            onWorldBookLongClick.takeIf { worldBookName != null })
        configurationBindingItem(ConfigurationBinding.Regex, regexName, onRegexClick,
            onRegexLongClick.takeIf { regexName != null })
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantPromptBindingsPreview() {
    MineChatTheme {
        AssistantPromptBindings("角色扮演增强", "世界观", null, {}, {}, {}, {}, {}, {})
    }
}
