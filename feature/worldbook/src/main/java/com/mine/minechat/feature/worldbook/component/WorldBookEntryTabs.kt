package com.mine.minechat.feature.worldbook.component

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorDropdownField
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EditorToggleField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookEntryUiState

// 条目编辑页「内容 / 关键字」两页签；高度由调用方 weight(1f) 约束，内部各自滚动。

// 内容页签：标题 + 注入内容（多行）。
@Composable
internal fun EntryContentTab(
    uiState: WorldBookEntryUiState,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_field_title),
            value = uiState.title,
            onValueChange = onTitleChange,
        )
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_field_content),
            value = uiState.content,
            onValueChange = onContentChange,
            minLines = 6,
        )
    }
}

// 关键字页签：主/副关键字 + 匹配选项 + 选择性激活；关键字逻辑仅选择性激活时出现。
@Composable
internal fun EntryKeysTab(
    uiState: WorldBookEntryUiState,
    onKeysTextChange: (String) -> Unit,
    onKeysecondaryTextChange: (String) -> Unit,
    onSelectiveChange: (Boolean) -> Unit,
    onSelectiveLogicChange: (Int) -> Unit,
    onCaseSensitiveChange: (Boolean) -> Unit,
    onMatchWholeWordsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_field_keys),
            value = uiState.keysText,
            onValueChange = onKeysTextChange,
            minLines = 3,
            placeholder = stringResource(R.string.worldbook_entry_keys_placeholder),
        )
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_field_keysecondary),
            value = uiState.keysecondaryText,
            onValueChange = onKeysecondaryTextChange,
            minLines = 3,
            placeholder = stringResource(R.string.worldbook_entry_keys_placeholder),
        )
        // 匹配选项（条目级；斜杠 /re/flags 格式 key 自带旗标、覆盖此二项）
        EditorToggleField(
            label = stringResource(R.string.worldbook_entry_case_sensitive),
            checked = uiState.caseSensitive,
            onCheckedChange = onCaseSensitiveChange,
        )
        EditorToggleField(
            label = stringResource(R.string.worldbook_entry_match_whole_words),
            checked = uiState.matchWholeWords,
            onCheckedChange = onMatchWholeWordsChange,
        )
        EditorToggleField(
            label = stringResource(R.string.worldbook_entry_selective),
            checked = uiState.selective,
            onCheckedChange = onSelectiveChange,
        )
        if (uiState.selective) {
            EditorDropdownField(
                label = stringResource(R.string.worldbook_entry_selective_logic),
                valueKey = uiState.selectiveLogic.toString(),
                options = logicOptions(),
                onValueChange = { key -> onSelectiveLogicChange(key.toInt()) },
            )
        }
    }
}

// 副关键词逻辑选项：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL。
@Composable
private fun logicOptions(): List<Pair<String, String>> = listOf(
    "0" to stringResource(R.string.worldbook_entry_logic_and_any),
    "1" to stringResource(R.string.worldbook_entry_logic_not_all),
    "2" to stringResource(R.string.worldbook_entry_logic_not_any),
    "3" to stringResource(R.string.worldbook_entry_logic_and_all),
)

@Preview(showBackground = true)
@Composable
private fun WorldBookEntryTabsPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            EntryContentTab(
                uiState = WorldBookEntryUiState(title = "王城地理", content = "王城位于大陆中央……"),
                onTitleChange = {},
                onContentChange = {},
            )
            EntryKeysTab(
                uiState = WorldBookEntryUiState(keysText = "王城\n城堡", selective = true),
                onKeysTextChange = {},
                onKeysecondaryTextChange = {},
                onSelectiveChange = {},
                onSelectiveLogicChange = {},
                onCaseSensitiveChange = {},
                onMatchWholeWordsChange = {},
            )
        }
    }
}
