package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.Text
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
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.bindingItem
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 会话绑定页的提示词注入分区。
// 数据和写入按配置路由中的会话确定。
@Composable
internal fun InjectDetailBody(
    config: SessionConfig?,
    presets: List<TavernPreset>,
    worldBooks: List<WorldBook>,
    regexScripts: List<RegexGroup>,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onClearWorldBook: () -> Unit,
    onSelectRegex: (String) -> Unit,
    onClearRegex: () -> Unit,
) {
    var picker by remember { mutableStateOf<InjectPickerKind?>(null) }

    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val unbound = stringResource(R.string.chat_inject_unbound)

    // 预设永远有一份：空绑定 = 库里那条内置「默认预设」（BUILTIN 种子行，不可删）
    val presetId = config?.presetId?.takeIf { it.isNotBlank() } ?: BUILTIN_PRESET_ID
    val presetLabel = presets.firstOrNull { it.id == presetId }?.name?.ifBlank { untitled }
        ?: stringResource(R.string.chat_prompt_mode_preset_builtin)
    val bookIds = config?.worldBookGroupIds.orEmpty()
    val bookLabel = bookIds.joinToString("、") { id ->
        worldBooks.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id
    }.ifEmpty { null }
    val regexIds = config?.regexGroupIds.orEmpty()
    val regexLabel = regexIds.joinToString("、") { id ->
        regexScripts.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id
    }.ifEmpty { null }

    CardGroup(title = { Text(stringResource(R.string.chat_binding_prompt_section)) }) {
        bindingItem(
            title = { stringResource(R.string.chat_inject_preset) },
            description = { stringResource(R.string.chat_binding_preset_description) },
            noneText = { unbound },
            boundName = presetLabel,
            onClick = { picker = InjectPickerKind.Preset },
        )
        bindingItem(
            title = { stringResource(R.string.chat_inject_worldbook) },
            description = { stringResource(R.string.chat_binding_worldbook_description) },
            boundName = bookLabel,
            noneText = { unbound },
            onClick = { picker = InjectPickerKind.WorldBook },
            onLongClick = if (bookIds.isNotEmpty()) onClearWorldBook else null,
        )
        bindingItem(
            title = { stringResource(R.string.chat_inject_regex) },
            description = { stringResource(R.string.chat_binding_regex_description) },
            boundName = regexLabel,
            noneText = { unbound },
            onClick = { picker = InjectPickerKind.Regex },
            onLongClick = if (regexIds.isNotEmpty()) onClearRegex else null,
        )
    }

    picker?.let { kind ->
        InjectPickerDialogHost(
            kind = kind,
            config = config,
            presets = presets,
            worldBooks = worldBooks,
            regexScripts = regexScripts,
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
                    presetId = "p1",
                    worldBookGroupIds = listOf("w1"),
                ),
                presets = listOf(TavernPreset(id = "p1", name = "角色扮演增强")),
                worldBooks = listOf(WorldBook(id = "w1", name = "世界观")),
                regexScripts = emptyList(),
                onSelectPreset = {},
                onSelectWorldBook = {},
                onClearWorldBook = {},
                onSelectRegex = {},
                onClearRegex = {},
            )
        }
    }
}
