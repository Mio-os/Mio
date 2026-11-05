package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.feature.preset.PresetDetailUiState
import com.mine.minechat.feature.preset.R
import kotlinx.coroutines.launch

// 详情页无状态骨架：SettingsTabsPage +「条目/模板/参数/配置」四页签分发
@Composable
internal fun PresetDetailContent(
    uiState: PresetDetailUiState,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onParamsChange: (PresetModelParams) -> Unit,
    onEntryClick: (Int) -> Unit,
    onNavigateToRegexList: () -> Unit,
    onCreateEntry: () -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
) {
    // 条目列表状态宿主持有：添加后滚到新卡位需要它；页签切换不丢滚动位
    val entriesListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val mountedCount = uiState.entries.count { it.mounted }

    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.preset_detail_title) },
        tabs = listOf(
            stringResource(R.string.preset_tab_entries),
            stringResource(R.string.preset_tab_templates),
            stringResource(R.string.preset_tab_params),
            stringResource(R.string.preset_tab_config),
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        topBarActions = {
            // 「+」仅条目页签显示
            if (selectedTab == 0) {
                IconButton(onClick = {
                    onCreateEntry()
                    // 滚到新卡位：挂载组头(0) + 旧挂载数
                    scope.launch { entriesListState.animateScrollToItem(mountedCount + 1) }
                }) {
                    Icon(
                        imageVector = AppIcons.Add,
                        contentDescription = stringResource(R.string.preset_add_entry),
                    )
                }
            }
        },
    ) { animatedTab ->
        // 页签内容统一吃满剩余高度（weight 在骨架 ColumnScope 内一次求值下传）
        val tabModifier = Modifier
            .weight(1f)
            .padding(top = Dimens.spacingS)
        PresetDetailTabBody(
            uiState = uiState,
            selectedTab = animatedTab,
            tabModifier = tabModifier,
            entriesListState = entriesListState,
            onNameChange = onNameChange,
            onParamsChange = onParamsChange,
            onEntryClick = onEntryClick,
            onNavigateToRegexList = onNavigateToRegexList,
            onToggleEntry = onToggleEntry,
            onMountEntry = onMountEntry,
            onUnmountEntry = onUnmountEntry,
            onDeleteEntry = onDeleteEntry,
            onMoveEntry = onMoveEntry,
        )
    }
}

// 四页签分发：条目 / 模板 / 参数 / 配置
@Composable
private fun PresetDetailTabBody(
    uiState: PresetDetailUiState,
    selectedTab: Int,
    tabModifier: Modifier,
    entriesListState: LazyListState,
    onNameChange: (String) -> Unit,
    onParamsChange: (PresetModelParams) -> Unit,
    onEntryClick: (Int) -> Unit,
    onNavigateToRegexList: () -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
) {
    when (selectedTab) {
        0 -> PresetEntriesTab(
            entries = uiState.entries,
            listState = entriesListState,
            onEntryClick = onEntryClick,
            onToggleEntry = onToggleEntry,
            onMountEntry = onMountEntry,
            onUnmountEntry = onUnmountEntry,
            onDeleteEntry = onDeleteEntry,
            onMoveEntry = onMoveEntry,
            modifier = tabModifier,
        )
        1 -> PresetTemplatesTab(
            params = uiState.params,
            onParamsChange = onParamsChange,
            modifier = tabModifier,
        )
        2 -> PresetParamsTab(
            params = uiState.params,
            onParamsChange = onParamsChange,
            modifier = tabModifier,
        )
        else -> PresetConfigTab(
            name = uiState.name,
            onNameChange = onNameChange,
            params = uiState.params,
            onParamsChange = onParamsChange,
            regexCount = uiState.regexCount,
            onNavigateToRegexList = onNavigateToRegexList,
            modifier = tabModifier,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetDetailContentPreview() {
    MineChatTheme {
        PresetDetailContent(
            uiState = PresetDetailUiState(
                presetId = "p1",
                name = "默认预设",
                entries = listOf(
                    PresetEntry(
                        entryIndex = 0,
                        identifier = "main",
                        name = "主提示词",
                        systemPrompt = true,
                        mounted = true,
                    ),
                    PresetEntry(
                        entryIndex = 1,
                        identifier = "charDescription",
                        name = "角色描述",
                        marker = true,
                        mounted = true,
                    ),
                    PresetEntry(
                        entryIndex = 2,
                        identifier = "jailbreak",
                        name = "越狱",
                        mounted = false,
                    ),
                ),
                loaded = true,
            ),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            onNameChange = {},
            onParamsChange = {},
            onEntryClick = {},
            onNavigateToRegexList = {},
            onCreateEntry = {},
            onToggleEntry = { _, _ -> },
            onMountEntry = {},
            onUnmountEntry = {},
            onDeleteEntry = {},
            onMoveEntry = { _, _ -> },
        )
    }
}
