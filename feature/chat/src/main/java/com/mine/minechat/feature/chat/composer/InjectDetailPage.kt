package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

/**
 * 注入详情页（配置弹窗「绑定」块**单击**进入）：
 * **形状对齐助手 Tavern 绑定页**——四条绑定各占**一个独立分区气泡**（各自一张 CardGroup 卡，
 * 版式与助手页 `BindingBubble` 同款：分区小标题 + 卡内标题行 + 绑定名下挂），不再糊成一张大卡：
 *
 *  1. 注入方式（普通提示 / 预设）
 *  2. 预设（库里的真实预设，含不可删的「默认预设」）
 *  3. 世界书（未绑显「未绑定」，长按解绑）
 *  4. 正则（同上）
 *
 * 数据面 = 本会话快照（写经 [PromptModeViewModel] 分流：已建会话改快照 / 新聊天态折回助手出厂值）。
 * **页内零说明文案**（用户令）；**没有「助手绑定页」入口**（2026-10-26 用户令：会话已绑四件，跳助手页无用）。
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
    onBack: () -> Unit,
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

    ConfigDetailPage(title = stringResource(R.string.chat_config_binding), onBack = onBack) {
        BindingBubble(
            title = stringResource(R.string.chat_inject_mode),
            boundName = stringResource(
                if (mode == PromptMode.PRESET) R.string.chat_prompt_mode_preset
                else R.string.chat_prompt_mode_simple,
            ),
            onClick = { picker = InjectPickerKind.Mode },
        )
        BindingBubble(
            title = stringResource(R.string.chat_inject_preset),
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

/**
 * 单条绑定气泡（本模块版 `BindingBubble`，版式与助手绑定页逐项对齐）：
 * 分区小标题 + 卡内标题 + 绑定名下挂；`onLongClick` 非空才挂长按（无绑定则不挂）。
 */
@Composable
private fun BindingBubble(
    title: String,
    boundName: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    noneText: String = "",
) {
    CardGroup(title = { Text(title) }) {
        item(
            onClick = onClick,
            onLongClick = onLongClick,
            headlineContent = { Text(title) },
            // 内嵌胶囊（与助手绑定页同款 WideCapsule）：未绑定时显 noneText、次色
            supportingContent = { WideCapsule(text = boundName, noneText = noneText) },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun InjectDetailPagePreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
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
                onBack = {},
            )
        }
    }
}
