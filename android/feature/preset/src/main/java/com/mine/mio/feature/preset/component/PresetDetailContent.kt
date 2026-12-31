package com.mine.mio.feature.preset.component

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.feature.preset.PresetDetailUiState
import com.mine.mio.feature.preset.R
import kotlinx.coroutines.flow.first
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 详情页无状态骨架：SettingsTabsPage +「条目/配置」页签分发
@Composable
internal fun PresetDetailContent(
    uiState: PresetDetailUiState,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onEntryClick: (Int) -> Unit,
    onCreateEntry: () -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
    onSquashChange: (Boolean) -> Unit = {},
    onDiscard: () -> Unit = onBack,
) {
    // 条目列表状态宿主持有：添加后待新项完成重组再温和滚入视野；页签切换不丢滚动位
    val entriesListState = rememberLazyListState()
    val mountedCount = remember(uiState.entries) { uiState.entries.count { it.mounted } }
    var pendingRevealIndex by remember { mutableIntStateOf(-1) }

    // 等新建条目真正进入 LazyColumn 布局后再决定是否滚动，杜绝当帧抢跑与猛拉顶边导致的整表闪跳
    LaunchedEffect(pendingRevealIndex, mountedCount) {
        val targetIndex = pendingRevealIndex
        if (targetIndex < 0 || mountedCount < targetIndex) return@LaunchedEffect
        snapshotFlow { entriesListState.layoutInfo.totalItemsCount }.first { it > targetIndex }
        entriesListState.revealItemGently(targetIndex)
        pendingRevealIndex = -1
    }

    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.preset_detail_title) },
        tabs = listOf(
            stringResource(R.string.preset_tab_entries),
            stringResource(R.string.preset_tab_config),
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        topBarActions = {
            if (uiState.errorMessage != null) {
                MioTextButton(onClick = onDiscard) {
                    Text(stringResource(R.string.preset_discard))
                }
            }
            // 「+」仅条目页签显示
            if (selectedTab == 0) {
                MioIconButton(onClick = {
                    pendingRevealIndex = mountedCount + 1
                    onCreateEntry()
                }) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                        contentDescription = stringResource(R.string.preset_add_entry),
                    )
                }
            }
        },
    ) { animatedTab ->
        // 页签内容统一吃满剩余高度（weight 在骨架 ColumnScope 内一次求值下传）
        val tabModifier = Modifier
            .weight(1f)
            .padding(top = MaterialTheme.mioSpacing.s)
        PresetDetailTabBody(
            uiState = uiState,
            selectedTab = animatedTab,
            tabModifier = tabModifier,
            entriesListState = entriesListState,
            onNameChange = onNameChange,
            onSquashChange = onSquashChange,
            onEntryClick = onEntryClick,
            onToggleEntry = onToggleEntry,
            onMountEntry = onMountEntry,
            onUnmountEntry = onUnmountEntry,
            onDeleteEntry = onDeleteEntry,
            onMoveEntry = onMoveEntry,
        )
    }
}

// 温和滚入视野：目标已在安全可视区 [0, contentBottom] 完整露出则不动；贴底/离屏时只滚到刚好露全，不强行顶到视口顶边。
private suspend fun LazyListState.revealItemGently(targetIndex: Int) {
    val info = layoutInfo
    val contentTop = 0
    val contentBottom = (info.viewportEndOffset - info.afterContentPadding).coerceAtLeast(0)
    val visible = info.visibleItemsInfo.firstOrNull { it.index == targetIndex }
    if (visible != null) {
        val itemEnd = visible.offset + visible.size
        when {
            itemEnd > contentBottom -> animateScrollBy((itemEnd - contentBottom).toFloat())
            visible.offset < contentTop -> animateScrollBy((visible.offset - contentTop).toFloat())
        }
        return
    }
    val estHeight = info.visibleItemsInfo.lastOrNull()?.size ?: 0
    val bottomAlignOffset = -(contentBottom - estHeight).coerceAtLeast(0)
    animateScrollToItem(targetIndex, scrollOffset = bottomAlignOffset)
}

// 条目和配置页签
@Composable
private fun PresetDetailTabBody(
    uiState: PresetDetailUiState,
    selectedTab: Int,
    tabModifier: Modifier,
    entriesListState: LazyListState,
    onNameChange: (String) -> Unit,
    onEntryClick: (Int) -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
    onSquashChange: (Boolean) -> Unit = {},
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
        else -> PresetConfigTab(
            name = uiState.name,
            onNameChange = onNameChange,
            onSquashChange = onSquashChange,
            squashSystemMessages = uiState.squashSystemMessages,
            modifier = tabModifier,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetDetailContentPreview() {
    MioTheme {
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
            onEntryClick = {},
            onCreateEntry = {},
            onToggleEntry = { _, _ -> },
            onMountEntry = {},
            onUnmountEntry = {},
            onDeleteEntry = {},
            onMoveEntry = { _, _ -> },
        )
    }
}
