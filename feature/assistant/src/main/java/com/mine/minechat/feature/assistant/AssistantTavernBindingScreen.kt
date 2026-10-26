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
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.feature.assistant.component.BindingKind
import com.mine.minechat.feature.assistant.component.TavernBindingClearDialog
import com.mine.minechat.feature.assistant.component.TavernBindingPickerDialogs
import com.mine.minechat.core.designsystem.component.WideCapsule
import org.koin.androidx.compose.koinViewModel

/**
 * Tavern 绑定子页（助手详情·基础设定第三气泡）：三个大气泡选择器，
 * 顺序 ①预设 ②世界书 ③正则，样式对齐助手设定的背景图选择气泡（宽胶囊、未选为空）。
 * 1:1:1 语义——一个助手绑一个全局预设 + 挂一个全局世界书 + 挂一个全局正则，
 * 弹窗只列全局库。点气泡 → 居中选择弹窗（点行暂选、「确定」提交换绑，VM 即时 upsert
 * 无保存按钮）；长按已绑定气泡行 → ConfirmDeleteDialog 解绑（2026-09-18 拍板，
 * 与背景图长按移除同一套交互，弹窗内「清除绑定」行已退役）。
 * 2026-09-26 ④ B批拆包：picker/解绑两弹层宿主整迁 component/TavernBindingDialogs.kt
 * （主件有效 84 → ~44，同文件拆会顶破 Screen 200 行门），BindingKind 随迁（private→internal）。
 */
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
    // 注入模式两选（B5）：复用 TavernBindingDialog（点行暂选、「确定」提交，即时 upsert）
    var showPromptModePicker by remember { mutableStateOf(false) }

    val a = assistant
    val untitled = stringResource(R.string.assistant_binding_untitled)
    // 1:1:1 取绑定：presetId 直读；世界书 / 正则取引用列表首元素；无名展示回落「未命名」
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
    // 注入模式两选（B5）：SIMPLE = 简单路线（下方绑定暂不生效）；PRESET = 预设路线全开。
    // 值域恒两枚（PromptMode），不得扩成第三档（铁律 → st-boundary.md §1 第 5 条）。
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
    // 长按解绑确认（与背景图长按移除同款公共弹窗）：标题「解除绑定」+ 带种类名 message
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
    SettingsPage(
        title = stringResource(R.string.assistant_tavern_binding),
        onBack = onBack,
    ) {
        // 注入模式（B5，顶部总闸）：值随模式带生效说明——SIMPLE 下三行绑定仍可保存、只是不消费（D5）
        BindingBubble(
            title = stringResource(R.string.assistant_prompt_mode),
            boundName = stringResource(
                if (promptMode == PromptMode.PRESET) R.string.assistant_prompt_mode_value_preset
                else R.string.assistant_prompt_mode_value_simple,
            ),
            onClick = onPromptModeClick,
            onLongClick = null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_preset),
            boundName = presetName,
            onClick = onPresetClick,
            onLongClick = if (presetName != null) onPresetLongClick else null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_worldbook),
            boundName = worldBookName,
            onClick = onWorldBookClick,
            onLongClick = if (worldBookName != null) onWorldBookLongClick else null,
        )
        BindingBubble(
            title = stringResource(R.string.assistant_binding_regex),
            boundName = regexName,
            onClick = onRegexClick,
            onLongClick = if (regexName != null) onRegexLongClick else null,
        )
    }
}

/** 单个绑定气泡区块：标题 + 宽胶囊（版式对齐助手设定「背景图」独立区块）；已绑定时长按解绑。 */
@Composable
private fun BindingBubble(
    title: String,
    boundName: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    CardGroup(title = { Text(title) }) {
        item(
            onClick = onClick,
            onLongClick = onLongClick,
            headlineContent = { Text(title) },
            supportingContent = {
                WideCapsule(
                    text = boundName,
                    noneText = stringResource(R.string.assistant_binding_none),
                )
            },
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
            BindingBubble(title = "预设", boundName = "角色扮演增强", onClick = {}, onLongClick = {})
            BindingBubble(title = "世界书", boundName = null, onClick = {}, onLongClick = null)
        }
    }
}
