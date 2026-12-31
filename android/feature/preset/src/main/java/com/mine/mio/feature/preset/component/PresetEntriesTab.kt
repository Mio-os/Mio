package com.mine.mio.feature.preset.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.SectionLabel
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.feature.preset.R
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 列表中非条目 item 的 key（组头 / 空提示），与条目 identifier 不冲突
private const val KeyMountedLabel = "label_mounted"
private const val KeyUnmountedLabel = "label_unmounted"
private const val KeyEmptyHint = "hint_empty"

// 「条目」页签：已挂载区（拖拽排序 + 左滑卸载/删除）+ 未挂载区（挂载按钮 + 左滑删除）；
// 拖拽 onMove 用 key → identifier 解析挂载区相对下标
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
    val mounted = remember(entries) { entries.filter { it.mounted } }
    val unmounted = remember(entries) { entries.filterNot { it.mounted } }
    val latestMountedKeys by rememberUpdatedState(remember(mounted) { mounted.map { it.identifier } })
    val latestOnMove by rememberUpdatedState(onMoveEntry)

    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = latestMountedKeys.indexOf(from.key)
        val toIndex = latestMountedKeys.indexOf(to.key)
        if (fromIndex != -1 && toIndex != -1) latestOnMove(fromIndex, toIndex)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = MaterialTheme.mioBaselines.pageSideInset,
            end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current,
            bottom = MaterialTheme.mioBaselines.segmentTabClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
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

// 条目列表 item 块：挂载组头 → 挂载条目（拖拽把手）→ 空提示 → 未挂载组头+条目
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
    item(key = KeyMountedLabel, contentType = "section-label") {
        SectionLabel(text = stringResource(R.string.preset_section_mounted))
    }
    items(mounted, key = { it.identifier }, contentType = { "mounted-entry" }) { entry ->
        ReorderableItem(state = reorderableState, key = entry.identifier) { isDragging ->
            MountedEntryCard(
                entry = entry,
                isDragging = isDragging,
                dragHandleModifier = Modifier.longPressDraggableHandle(),
                onClick = { onEntryClick(entry.entryIndex) },
                onToggle = { enabled -> onToggleEntry(entry.identifier, enabled) },
                onUnmount = { onUnmountEntry(entry.identifier) },
                onDelete = { onDeleteEntry(entry.identifier) },
            )
        }
    }
    if (entries.isEmpty()) {
        item(key = KeyEmptyHint, contentType = "empty-hint") {
            // 区内 in-flow 空态提示：样式统一走公共 EmptyStateHint
            EmptyStateHint(
                text = stringResource(R.string.preset_entries_empty),
                modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.m),
            )
        }
    }
    if (unmounted.isNotEmpty()) {
        item(key = KeyUnmountedLabel, contentType = "section-label") {
            SectionLabel(text = stringResource(R.string.preset_section_unmounted))
        }
        items(unmounted, key = { it.identifier }, contentType = { "unmounted-entry" }) { entry ->
            UnmountedEntryCard(
                entry = entry,
                onClick = { onEntryClick(entry.entryIndex) },
                onMount = { onMountEntry(entry.identifier) },
                onDelete = { onDeleteEntry(entry.identifier) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetEntriesTabPreview() {
    MioTheme {
        PresetEntriesTab(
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
                    enabled = false,
                    mounted = true,
                ),
                PresetEntry(
                    entryIndex = 2,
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
