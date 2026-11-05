package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 注入页内容体（配置盒「绑定」整页路由的正文）：注入方式/预设/世界书/正则四条绑定各占一个 BindingBubble 分区气泡。
// 数据 = 本会话快照，写经 PromptModeViewModel 分流；页内零说明文案。
@Composable
internal fun InjectDetailBody(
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
) {
    var picker by remember { mutableStateOf<InjectPickerKind?>(null) }

    val mode = config?.promptMode ?: PromptMode.DEFAULT
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val unbound = stringResource(R.string.chat_inject_unbound)

    // 预设永远有一份：空绑定 = 库里那条内置「默认预设」（BUILTIN 种子行，不可删）
    val presetId = config?.presetId?.takeIf { it.isNotBlank() } ?: BUILTIN_PRESET_ID
    val presetLabel = presets.firstOrNull { it.id == presetId }?.name?.ifBlank { untitled }
        ?: stringResource(R.string.chat_prompt_mode_preset_builtin)
    val bookId = config?.referencedWorldBookIds?.firstOrNull()
    val bookLabel = bookId?.let { id ->
        worldBooks.firstOrNull { it.id == id }?.name?.ifBlank { untitled }
            ?: stringResource(R.string.chat_inject_dangling)
    }
    val regexId = config?.referencedRegexScriptIds?.firstOrNull()
    val regexLabel = regexId?.let { id ->
        regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled }
            ?: stringResource(R.string.chat_inject_dangling)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        BindingBubble(
            title = stringResource(R.string.chat_inject_mode),
            noneText = unbound,
            boundName = stringResource(
                if (mode == PromptMode.PRESET) R.string.chat_prompt_mode_preset
                else R.string.chat_prompt_mode_simple,
            ),
            onClick = { picker = InjectPickerKind.Mode },
        )
        BindingBubble(
            title = stringResource(R.string.chat_inject_preset),
            noneText = unbound,
            boundName = presetLabel,
            onClick = { picker = InjectPickerKind.Preset },
        )
        BindingBubble(
            title = stringResource(R.string.chat_inject_worldbook),
            boundName = bookLabel,
            noneText = unbound,
            onClick = { picker = InjectPickerKind.WorldBook },
            onLongClick = if (bookId != null) onClearWorldBook else null,
        )
        BindingBubble(
            title = stringResource(R.string.chat_inject_regex),
            boundName = regexLabel,
            noneText = unbound,
            onClick = { picker = InjectPickerKind.Regex },
            onLongClick = if (regexId != null) onClearRegex else null,
        )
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
            onDismiss = { picker = null },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun InjectDetailBodyPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            InjectDetailBody(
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
            )
        }
    }
}
