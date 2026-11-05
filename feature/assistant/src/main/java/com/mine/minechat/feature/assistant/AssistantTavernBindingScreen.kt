package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.feature.assistant.component.BindingKind
import com.mine.minechat.feature.assistant.component.TavernBindingClearDialog
import com.mine.minechat.feature.assistant.component.TavernBindingPickerDialogs
import org.koin.androidx.compose.koinViewModel

// Tavern 绑定子页：注入模式 + 预设 / 世界书 / 正则三个绑定气泡（1:1:1，选中即换绑、长按解绑）。
@Composable
fun AssistantTavernBindingScreen(
    assistantId: String,
    viewModel: AssistantTavernBindingViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val worldBooks by viewModel.worldBooks.collectAsStateWithLifecycle()
    val regexScripts by viewModel.regexScripts.collectAsStateWithLifecycle()
    var pickerFor by remember { mutableStateOf<BindingKind?>(null) }
    var clearFor by remember { mutableStateOf<BindingKind?>(null) }
    // 注入模式两选：点行暂选、「确定」提交，即时 upsert
    var showPromptModePicker by remember { mutableStateOf(false) }

    val a = assistant
    val untitled = stringResource(R.string.assistant_binding_untitled)
    // 1:1:1 取绑定：世界书 / 正则取引用列表首元素
    val boundPresetId = a?.presetId?.takeIf { it.isNotBlank() }
    val boundBookId = a?.referencedWorldBookIds?.firstOrNull()
    val boundRegexId = a?.referencedRegexScriptIds?.firstOrNull()

    AssistantTavernBindingContent(
        promptMode = a?.promptMode ?: PromptMode.DEFAULT,
        presetName = presets.firstOrNull { it.id == boundPresetId }?.name?.ifBlank { untitled },
        worldBookName = worldBooks.firstOrNull { it.id == boundBookId }?.name?.ifBlank { untitled },
        regexName = regexScripts.firstOrNull { it.id == boundRegexId }?.name?.ifBlank { untitled },
        onBack = onBack,
        onPromptModeClick = { showPromptModePicker = true },
        onPresetClick = { pickerFor = BindingKind.PRESET },
        onWorldBookClick = { pickerFor = BindingKind.WORLD_BOOK },
        onRegexClick = { pickerFor = BindingKind.REGEX },
        onPresetLongClick = { clearFor = BindingKind.PRESET },
        onWorldBookLongClick = { clearFor = BindingKind.WORLD_BOOK },
        onRegexLongClick = { clearFor = BindingKind.REGEX },
    )

    TavernBindingPickerDialogs(
        pickerFor = pickerFor,
        presetOptions = presets.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        worldBookOptions = worldBooks.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        regexOptions = regexScripts.map { TavernBindingOption(it.id, it.name.ifBlank { untitled }) },
        boundPresetId = boundPresetId, boundBookId = boundBookId, boundRegexId = boundRegexId,
        onSelectPreset = viewModel::onPresetSelect, onSelectWorldBook = viewModel::onWorldBookSelect,
        onSelectRegex = viewModel::onRegexSelect, onDismiss = { pickerFor = null },
    )
    // 注入模式两选：SIMPLE = 简单路线；PRESET = 预设路线全开。值域恒两枚，不得扩第三档。
    if (showPromptModePicker) {
        TavernBindingDialog(
            title = stringResource(R.string.assistant_prompt_mode),
            options = listOf(
                TavernBindingOption(
                    PromptMode.SIMPLE.name,
                    stringResource(R.string.assistant_prompt_mode_simple),
                ),
                TavernBindingOption(
                    PromptMode.PRESET.name,
                    stringResource(R.string.assistant_prompt_mode_preset),
                ),
            ),
            selectedId = (a?.promptMode ?: PromptMode.DEFAULT).name,
            onConfirm = { id ->
                viewModel.onPromptModeSelect(PromptMode.ofColumn(id))
                showPromptModePicker = false
            },
            onDismiss = { showPromptModePicker = false },
        )
    }
    // 长按解绑确认弹窗
    TavernBindingClearDialog(
        kind = clearFor,
        onClearPreset = viewModel::onPresetClear, onClearWorldBook = viewModel::onWorldBookClear,
        onClearRegex = viewModel::onRegexClear, onDismiss = { clearFor = null },
    )
}

@Composable
private fun AssistantTavernBindingContent(
    promptMode: PromptMode,
    presetName: String?,
    worldBookName: String?,
    regexName: String?,
    onBack: () -> Unit,
    onPromptModeClick: () -> Unit,
    onPresetClick: () -> Unit,
    onWorldBookClick: () -> Unit,
    onRegexClick: () -> Unit,
    onPresetLongClick: () -> Unit,
    onWorldBookLongClick: () -> Unit,
    onRegexLongClick: () -> Unit,
) {
    val noneText = stringResource(R.string.assistant_binding_none)
    SettingsPage(
        title = stringResource(R.string.assistant_tavern_binding),
        onBack = onBack,
    ) {
        // 注入模式总闸：SIMPLE 下三行绑定仍可保存、只是不消费
        BindingBubble(
            title = stringResource(R.string.assistant_prompt_mode),
            boundName = stringResource(
                if (promptMode == PromptMode.PRESET) R.string.assistant_prompt_mode_value_preset
                else R.string.assistant_prompt_mode_value_simple,
            ),
            noneText = noneText,
            onClick = onPromptModeClick,
            onLongClick = null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_preset),
            boundName = presetName,
            noneText = noneText,
            onClick = onPresetClick,
            onLongClick = if (presetName != null) onPresetLongClick else null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_worldbook),
            boundName = worldBookName,
            noneText = noneText,
            onClick = onWorldBookClick,
            onLongClick = if (worldBookName != null) onWorldBookLongClick else null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_regex),
            boundName = regexName,
            noneText = noneText,
            onClick = onRegexClick,
            onLongClick = if (regexName != null) onRegexLongClick else null,
        )
    }
}


@Preview(showBackground = true)
@Composable
private fun BindingBubblePreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Dimens.spacingL),
        ) {
            BindingBubble(title = "预设", boundName = "角色扮演增强", noneText = "未绑定", onClick = {})
            BindingBubble(title = "世界书", boundName = null, noneText = "未绑定", onClick = {})
        }
    }
}
