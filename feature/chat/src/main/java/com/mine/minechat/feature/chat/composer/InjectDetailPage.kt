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
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.configurationBindingItem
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

    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(
            binding = ConfigurationBinding.Preset,
            value = presetLabel,
            onClick = { picker = InjectPickerKind.Preset },
        )
        configurationBindingItem(
            binding = ConfigurationBinding.WorldBook,
            value = bookLabel,
            onClick = { picker = InjectPickerKind.WorldBook },
            onClear = if (bookIds.isNotEmpty()) onClearWorldBook else null,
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
