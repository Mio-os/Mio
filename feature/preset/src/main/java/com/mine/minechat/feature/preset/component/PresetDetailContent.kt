package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.feature.preset.PresetDetailUiState
import com.mine.minechat.feature.preset.R

/**
 * 详情页无状态骨架：套 [SettingsTabsPage]（折叠顶栏 + 键盘 inset 由骨架统一消费）+
 * 「条目 / 模板 / 参数 / 配置」四页签分发。自 PresetDetailScreen 拆出守 200 行软上限
 * （对齐 RegexEditorSections 先例）；Screen 只持 VM 注入、草稿冲刷时机与页签选中态。
 *
 * 2026-09-26 ④ A批拆包：主件只留骨架 + 页签胶囊条；四页签 when 分发拆 [PresetDetailTabBody]，
 * 重复四份的 weight(1f)+top padding 归一为 tabModifier 一次求值传入。
 */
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
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.preset_detail_title) },
        onBack = onBack,
    ) {
        SegmentTabRow(
            tabs = listOf(
                stringResource(R.string.preset_tab_entries),
                stringResource(R.string.preset_tab_templates),
                stringResource(R.string.preset_tab_params),
                stringResource(R.string.preset_tab_config),
            ),
            selected = selectedTab,
            onSelect = onTabSelect,
            // 内容页签各自持 pageSideInset → 骨架 horizontalPadding 留 false，胶囊条自带水平页边距
            modifier = Modifier.padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingM),
        )
        // 页签内容统一吃满剩余高度（weight 需求在骨架 ColumnScope 内一次求值，再作参数下传）
        val tabModifier = Modifier
            .weight(1f)
            .padding(top = Dimens.spacingS)
        PresetDetailTabBody(
            uiState = uiState,
            selectedTab = selectedTab,
            tabModifier = tabModifier,
            onNameChange = onNameChange,
            onParamsChange = onParamsChange,
            onEntryClick = onEntryClick,
            onNavigateToRegexList = onNavigateToRegexList,
            onCreateEntry = onCreateEntry,
            onToggleEntry = onToggleEntry,
            onMountEntry = onMountEntry,
            onUnmountEntry = onUnmountEntry,
            onDeleteEntry = onDeleteEntry,
            onMoveEntry = onMoveEntry,
        )
    }
}

/** 四页签分发（2026-09-26 ④ A批拆包自 PresetDetailContent）：条目 / 模板 / 参数 / 配置。 */
@Composable
private fun PresetDetailTabBody(
    uiState: PresetDetailUiState,
    selectedTab: Int,
    tabModifier: Modifier,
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
    when (selectedTab) {
        0 -> PresetEntriesTab(
            name = uiState.name,
            entries = uiState.entries,
            onNameChange = onNameChange,
            onEntryClick = onEntryClick,
            onCreateEntry = onCreateEntry,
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
                isDefault = true,
                entries = listOf(
                    PresetEntry(
                        entryIndex = 0,
                        id = "e1",
                        identifier = "main",
                        name = "主提示词",
                        systemPrompt = true,
                        mounted = true,
                    ),
                    PresetEntry(
                        entryIndex = 1,
                        id = "e2",
                        identifier = "charDescription",
                        name = "角色描述",
                        marker = true,
                        mounted = true,
                    ),
                    PresetEntry(
                        entryIndex = 2,
                        id = "e3",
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
