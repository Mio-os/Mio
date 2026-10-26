package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 注入页私有尺寸（集中声明，ui-rules §3.7）
private val InjectRowCorner = 12.dp
private val InjectPickerMaxHeight = 420.dp

/**
 * 注入详情页（配置弹窗「绑定」块**单击**进入；2026-10-26 用户令：与助手 Tavern 绑定页同构）：
 * 主格栅左滑进来，高度随内容自适应；**四行绑定 + 助手出厂入口**，行内直接显当前绑定的名字。
 *
 * - 注入方式：普通提示 / 预设（总闸）；
 * - 预设：当前绑定预设（未绑 = 内置默认）；长按解绑回内置默认；
 * - 世界书：当前绑定世界书（未绑 = 未绑定）；长按解绑；
 * - 正则：当前绑定正则（未绑 = 未绑定）；长按解绑。
 *
 * 与助手绑定页的差别只有数据面：这里读写**本会话快照**（助手页 = 新会话出厂值）。
 * **页内不留说明文案**（用户令：不要太多提示）。
 */
@Composable
internal fun InjectDetailPage(
    config: SessionConfig?,
    presets: List<TavernPreset>,
    worldBooks: List<WorldBook>,
    regexScripts: List<RegexScript>,
    onSelectMode: (PromptMode) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onClearWorldBook: () -> Unit,
    onSelectRegex: (String) -> Unit,
    onClearRegex: () -> Unit,
    onOpenAssistantBinding: () -> Unit,
    onBack: () -> Unit,
) {
    var modePicker by remember { mutableStateOf(false) }
    var presetPicker by remember { mutableStateOf(false) }
    var bookPicker by remember { mutableStateOf(false) }
    var regexPicker by remember { mutableStateOf(false) }

    val mode = config?.promptMode ?: PromptMode.DEFAULT
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val dangling = stringResource(R.string.chat_inject_dangling)
    val unbound = stringResource(R.string.chat_inject_unbound)

    val presetBound = !config?.presetId.isNullOrBlank()
    val presetLabel = if (!presetBound) {
        stringResource(R.string.chat_prompt_mode_preset_builtin)
    } else {
        presets.firstOrNull { it.id == config?.presetId }?.name?.ifBlank { untitled } ?: dangling
    }
    val bookId = config?.referencedWorldBookIds?.firstOrNull()
    val bookLabel = bookId?.let { id ->
        worldBooks.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: dangling
    }
    val regexId = config?.referencedRegexScriptIds?.firstOrNull()
    val regexLabel = regexId?.let { id ->
        regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: dangling
    }

    ConfigDetailPage(title = stringResource(R.string.chat_config_binding), onBack = onBack) {
        ConfigDetailSection(title = stringResource(R.string.chat_inject_section_binding)) {
            InjectRow(
                label = stringResource(R.string.chat_inject_mode),
                value = stringResource(
                    if (mode == PromptMode.PRESET) R.string.chat_prompt_mode_preset
                    else R.string.chat_prompt_mode_simple,
                ),
                onClick = { modePicker = true },
            )
            InjectRow(
                label = stringResource(R.string.chat_inject_preset),
                value = presetLabel,
                onClick = { presetPicker = true },
                onLongClick = if (presetBound) {
                    {
                        onSelectPreset("")
                    }
                } else {
                    null
                },
            )
            InjectRow(
                label = stringResource(R.string.chat_inject_worldbook),
                value = bookLabel ?: unbound,
                onClick = { bookPicker = true },
                onLongClick = if (bookId != null) onClearWorldBook else null,
            )
            InjectRow(
                label = stringResource(R.string.chat_inject_regex),
                value = regexLabel ?: unbound,
                onClick = { regexPicker = true },
                onLongClick = if (regexId != null) onClearRegex else null,
            )
        }
        ConfigDetailSection(title = stringResource(R.string.chat_inject_section_factory)) {
            InjectRow(
                label = stringResource(R.string.chat_inject_open_assistant),
                value = stringResource(R.string.chat_inject_chevron),
                onClick = onOpenAssistantBinding,
            )
        }
    }

    val picker: InjectPickerKind? = when {
        modePicker -> InjectPickerKind.Mode
        presetPicker -> InjectPickerKind.Preset
        bookPicker -> InjectPickerKind.WorldBook
        regexPicker -> InjectPickerKind.Regex
        else -> null
    }
    picker?.let { kind ->
        InjectPickerDialogHost(
            kind = kind,
            config = config,
            presets = presets,
            worldBooks = worldBooks,
            regexScripts = regexScripts,
            onSelectMode = onSelectMode,
            onSelectPreset = onSelectPreset,
            onSelectWorldBook = onSelectWorldBook,
            onClearWorldBook = onClearWorldBook,
            onSelectRegex = onSelectRegex,
            onClearRegex = onClearRegex,
            onDismiss = {
                modePicker = false
                presetPicker = false
                bookPicker = false
                regexPicker = false
            },
        )
    }
}
/** 一行「标签 + 当前绑定名」：点 = 换，长按 = 解绑（无绑定时不挂长按）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InjectRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(InjectRowCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 选择弹层（四行共用）：限高内滚，点行即选并关。 */
@Composable
private fun InjectPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = InjectPickerMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                content()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_cancel))
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun InjectDetailPagePreview() {
    MineChatTheme {
        InjectDetailPage(
            config = SessionConfig(
                promptMode = PromptMode.PRESET,
                presetId = "p1",
                referencedWorldBookIds = listOf("w1"),
            ),
            presets = listOf(TavernPreset(id = "p1", name = "角色扮演增强")),
            worldBooks = listOf(WorldBook(id = "w1", name = "世界观")),
            regexScripts = emptyList(),
            onSelectMode = {},
            onSelectPreset = {},
            onSelectWorldBook = {},
            onClearWorldBook = {},
            onSelectRegex = {},
            onClearRegex = {},
            onOpenAssistantBinding = {},
            onBack = {},
        )
    }
}
