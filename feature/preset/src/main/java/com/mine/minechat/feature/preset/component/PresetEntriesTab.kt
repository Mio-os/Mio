package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SectionLabel
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.feature.preset.R
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

// 列表中非条目 item 的 key（组头 / 空提示），与条目 id 不冲突
private const val KeyMountedLabel = "label_mounted"
private const val KeyUnmountedLabel = "label_unmounted"
private const val KeyEmptyHint = "hint_empty"

/**
 * 详情页「条目」页签：**纯条目列表**——已挂载区（长按把手拖拽排序 + 左滑卸载/删除）
 * + 未挂载区（挂载按钮 + 左滑删除）。
 * 2026-10-07 批二语义重排（用户拍板三点）：① 名称输入头迁配置页签第一位（本页签纯条目
 * 管理）；② 底部悬浮「添加条目」退役 → 顶栏右上「+」（仅本页签显示，宿主
 * PresetDetailContent topBarActions，提供商「保存仅配置页」同款 actions 随 tab 显隐）；
 * ③ [listState] 由宿主持有——顶栏「+」点击后 animateScrollToItem(挂载组头(0) + 旧挂载数)，
 * 新卡恰落挂载区末尾（原悬浮按钮同款滚动定位逻辑平移，偏移自 +2 改 +1——名称头退役）。
 * 拖拽 onMove 用 key → id 解析挂载区相对下标——列表含组头/空提示等非条目项，
 * from.index 带组头偏移不可直接用（对齐 MR 的 key 解析法）。
 */
@Composable
internal fun PresetEntriesTab(
    entries: List<PresetEntry>,
    listState: LazyListState,
    onEntryClick: (Int) -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mounted = entries.filter { it.mounted }
    val unmounted = entries.filterNot { it.mounted }
    val mountedIds = mounted.map { it.id }

    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = mountedIds.indexOf(from.key)
        val toIndex = mountedIds.indexOf(to.key)
        if (fromIndex != -1 && toIndex != -1) onMoveEntry(fromIndex, toIndex)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.pageSideInset,
            end = Dimens.pageSideInset,
            bottom = Dimens.segmentTabClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        presetEntryItems(
            entries = entries,
            mounted = mounted,
            unmounted = unmounted,
            reorderableState = reorderableState,
            onEntryClick = onEntryClick,
            onToggleEntry = onToggleEntry,
            onMountEntry = onMountEntry,
            onUnmountEntry = onUnmountEntry,
            onDeleteEntry = onDeleteEntry,
        )
    }
}

/** 条目列表 item 块（2026-09-26 ④ A批拆包自 PresetEntriesTab）：挂载组头 →
 *  挂载条目（拖拽把手）→ 空提示 → 未挂载组头+条目。 */
private fun LazyListScope.presetEntryItems(
    entries: List<PresetEntry>,
    mounted: List<PresetEntry>,
    unmounted: List<PresetEntry>,
    reorderableState: ReorderableLazyListState,
    onEntryClick: (Int) -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    item(key = KeyMountedLabel) {
        SectionLabel(text = stringResource(R.string.preset_section_mounted))
    }
    items(mounted, key = { it.id }) { entry ->
        ReorderableItem(state = reorderableState, key = entry.id) { isDragging ->
            MountedEntryCard(
                entry = entry,
                isDragging = isDragging,
                dragHandleModifier = Modifier.longPressDraggableHandle(),
                onClick = { onEntryClick(entry.entryIndex) },
                onToggle = { enabled -> onToggleEntry(entry.id, enabled) },
                onUnmount = { onUnmountEntry(entry.id) },
                onDelete = { onDeleteEntry(entry.id) },
            )
        }
    }
    if (entries.isEmpty()) {
        item(key = KeyEmptyHint) {
            // 区内 in-flow 空态提示（挂载组头恒在上方，不适用整页双轴居中标准）：
            // 样式统一走公共 EmptyStateHint（2026-10-02 统一批）
            EmptyStateHint(
                text = stringResource(R.string.preset_entries_empty),
                modifier = Modifier.padding(vertical = Dimens.spacingM),
            )
        }
    }
    if (unmounted.isNotEmpty()) {
        item(key = KeyUnmountedLabel) {
            SectionLabel(text = stringResource(R.string.preset_section_unmounted))
        }
        items(unmounted, key = { it.id }) { entry ->
            UnmountedEntryCard(
                entry = entry,
                onClick = { onEntryClick(entry.entryIndex) },
                onMount = { onMountEntry(entry.id) },
                onDelete = { onDeleteEntry(entry.id) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetEntriesTabPreview() {
    MineChatTheme {
        PresetEntriesTab(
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
                    enabled = false,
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
            listState = rememberLazyListState(),
            onEntryClick = {},
            onToggleEntry = { _, _ -> },
            onMountEntry = {},
            onUnmountEntry = {},
            onDeleteEntry = {},
            onMoveEntry = { _, _ -> },
        )
    }
}
