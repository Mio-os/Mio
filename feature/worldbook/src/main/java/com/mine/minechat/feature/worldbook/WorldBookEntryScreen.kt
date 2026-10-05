package com.mine.minechat.feature.worldbook

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.component.EntryActivationTab
import com.mine.minechat.feature.worldbook.component.EntryContentTab
import com.mine.minechat.feature.worldbook.component.EntryKeysTab
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 世界书条目编辑页：套 [SettingsTabsPage] 骨架（键盘 inset 由骨架统一消费）+
 * 「内容 / 关键字 / 激活」三分段页签。
 * 无保存按钮——返回（顶栏 / 系统手势）即把草稿落库后出栈。
 */
@Composable
fun WorldBookEntryScreen(
    bookId: String,
    entryId: String,
    viewModel: WorldBookEntryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(bookId, entryId) { viewModel.load(bookId, entryId) }

    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.save()
            onBack()
        }
    }
    BackHandler { saveAndBack() }

    WorldBookEntryContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = saveAndBack,
        onTitleChange = viewModel::onTitleChange,
        onKeysTextChange = viewModel::onKeysTextChange,
        onKeysecondaryTextChange = viewModel::onKeysecondaryTextChange,
        onContentChange = viewModel::onContentChange,
        onConstantChange = viewModel::onConstantChange,
        onSelectiveChange = viewModel::onSelectiveChange,
        onSelectiveLogicChange = viewModel::onSelectiveLogicChange,
        onCaseSensitiveChange = viewModel::onCaseSensitiveChange,
        onMatchWholeWordsChange = viewModel::onMatchWholeWordsChange,
        onPositionChange = viewModel::onPositionChange,
        onDepthTextChange = viewModel::onDepthTextChange,
        onRoleChange = viewModel::onRoleChange,
        onSortOrderTextChange = viewModel::onSortOrderTextChange,
        onProbabilityTextChange = viewModel::onProbabilityTextChange,
        onUseProbabilityChange = viewModel::onUseProbabilityChange,
    )
}

/**
 * 条目编辑页主体（2026-09-26 ④ A批拆包）：本函数只留骨架 + 分发；缺失态提示拆 [EntryMissingHint]、
 * 页签胶囊条拆 [EntryTabStrip]、三页签 when 分发拆 [WorldBookEntryTabBody]（weight(1f) 归一
 * tabModifier 在骨架 ColumnScope 内一次求值下传）。
 */
@Composable
private fun WorldBookEntryContent(
    uiState: WorldBookEntryUiState,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onKeysTextChange: (String) -> Unit,
    onKeysecondaryTextChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onConstantChange: (Boolean) -> Unit,
    onSelectiveChange: (Boolean) -> Unit,
    onSelectiveLogicChange: (Int) -> Unit,
    onCaseSensitiveChange: (Boolean) -> Unit,
    onMatchWholeWordsChange: (Boolean) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onRoleChange: (Int) -> Unit,
    onSortOrderTextChange: (String) -> Unit,
    onProbabilityTextChange: (String) -> Unit,
    onUseProbabilityChange: (Boolean) -> Unit,
) {
    SettingsTabsPage(
        title = uiState.title.ifBlank { stringResource(R.string.worldbook_entry_title) },
        onBack = onBack,
        horizontalPadding = true,
    ) {
        if (uiState.loaded && !uiState.exists) {
            EntryMissingHint()
        } else {
            EntryTabStrip(selectedTab = selectedTab, onTabSelect = onTabSelect)
            val tabModifier = Modifier.weight(1f)
            WorldBookEntryTabBody(
                uiState = uiState,
                selectedTab = selectedTab,
                tabModifier = tabModifier,
                onTitleChange = onTitleChange,
                onKeysTextChange = onKeysTextChange,
                onKeysecondaryTextChange = onKeysecondaryTextChange,
                onContentChange = onContentChange,
                onConstantChange = onConstantChange,
                onSelectiveChange = onSelectiveChange,
                onSelectiveLogicChange = onSelectiveLogicChange,
                onCaseSensitiveChange = onCaseSensitiveChange,
                onMatchWholeWordsChange = onMatchWholeWordsChange,
                onPositionChange = onPositionChange,
                onDepthTextChange = onDepthTextChange,
                onRoleChange = onRoleChange,
                onSortOrderTextChange = onSortOrderTextChange,
                onProbabilityTextChange = onProbabilityTextChange,
                onUseProbabilityChange = onUseProbabilityChange,
            )
        }
    }
}

/** 条目缺失提示：居中灰字（2026-09-26 ④ A批拆包自 WorldBookEntryContent）。 */
@Composable
private fun EntryMissingHint() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.worldbook_entry_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 「内容 / 关键字 / 激活」三分段胶囊条。 */
@Composable
private fun EntryTabStrip(
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
) {
    SegmentTabRow(
        tabs = listOf(
            stringResource(R.string.worldbook_entry_tab_content),
            stringResource(R.string.worldbook_entry_tab_keys),
            stringResource(R.string.worldbook_entry_tab_activation),
        ),
        selected = selectedTab,
        onSelect = onTabSelect,
        modifier = Modifier.padding(vertical = Dimens.spacingM),
    )
}

/** 三页签分发（2026-09-26 ④ A批拆包自 WorldBookEntryContent）。 */
@Composable
private fun WorldBookEntryTabBody(
    uiState: WorldBookEntryUiState,
    selectedTab: Int,
    tabModifier: Modifier,
    onTitleChange: (String) -> Unit,
    onKeysTextChange: (String) -> Unit,
    onKeysecondaryTextChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onConstantChange: (Boolean) -> Unit,
    onSelectiveChange: (Boolean) -> Unit,
    onSelectiveLogicChange: (Int) -> Unit,
    onCaseSensitiveChange: (Boolean) -> Unit,
    onMatchWholeWordsChange: (Boolean) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onRoleChange: (Int) -> Unit,
    onSortOrderTextChange: (String) -> Unit,
    onProbabilityTextChange: (String) -> Unit,
    onUseProbabilityChange: (Boolean) -> Unit,
) {
    when (selectedTab) {
        0 -> EntryContentTab(
            uiState = uiState,
            onTitleChange = onTitleChange,
            onContentChange = onContentChange,
            modifier = tabModifier,
        )
        1 -> EntryKeysTab(
            uiState = uiState,
            onKeysTextChange = onKeysTextChange,
            onKeysecondaryTextChange = onKeysecondaryTextChange,
            onSelectiveChange = onSelectiveChange,
            onSelectiveLogicChange = onSelectiveLogicChange,
            onCaseSensitiveChange = onCaseSensitiveChange,
            onMatchWholeWordsChange = onMatchWholeWordsChange,
            modifier = tabModifier,
        )
        else -> EntryActivationTab(
            uiState = uiState,
            onConstantChange = onConstantChange,
            onPositionChange = onPositionChange,
            onDepthTextChange = onDepthTextChange,
            onRoleChange = onRoleChange,
            onSortOrderTextChange = onSortOrderTextChange,
            onUseProbabilityChange = onUseProbabilityChange,
            onProbabilityTextChange = onProbabilityTextChange,
            modifier = tabModifier,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorldBookEntryScreenPreview() {
    MineChatTheme {
        WorldBookEntryContent(
            uiState = WorldBookEntryUiState(
                loaded = true,
                exists = true,
                title = "王城地理",
                keysText = "王城\n城堡",
                content = "王城位于大陆中央……",
            ),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            onTitleChange = {},
            onKeysTextChange = {},
            onKeysecondaryTextChange = {},
            onContentChange = {},
            onConstantChange = {},
            onSelectiveChange = {},
            onSelectiveLogicChange = {},
            onCaseSensitiveChange = {},
            onMatchWholeWordsChange = {},
            onPositionChange = {},
            onDepthTextChange = {},
            onRoleChange = {},
            onSortOrderTextChange = {},
            onProbabilityTextChange = {},
            onUseProbabilityChange = {},
        )
    }
}
