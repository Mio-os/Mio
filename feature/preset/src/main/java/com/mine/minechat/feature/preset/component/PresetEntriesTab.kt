package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BottomCreateToolbar
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SectionLabel
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.feature.preset.R
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

// 列表中非条目 item 的 key（名称头 / 组头 / 空提示），与条目 id 不冲突
private const val KeyNameField = "header_name"
private const val KeyMountedLabel = "label_mounted"
private const val KeyUnmountedLabel = "label_unmounted"
private const val KeyEmptyHint = "hint_empty"

/**
 * 详情页「条目」页签：名称输入头 + 已挂载区（长按把手拖拽排序 + 左滑卸载/删除）
 * + 未挂载区（挂载按钮 + 左滑删除）+ 底部悬浮「添加条目」。
 * 拖拽 onMove 用 key → id 解析挂载区相对下标——列表含名称/组头等非条目项，
 * from.index 带头部偏移不可直接用（对齐 MR 的 key 解析法）。
 *
 * 2026-09-26 ④ A批拆包：主件只留列表态 + 拖拽 key 解析；五个 item 块原样下沉
 * LazyListScope 私有扩展 [presetEntryItems]（列表 DSL 规范做法），底部工具栏拆 [AddEntryToolbar]。
 */
@Composable
internal fun PresetEntriesTab(
    name: String,
    entries: List<PresetEntry>,
    onNameChange: (String) -> Unit,
    onEntryClick: (Int) -> Unit,
    onCreateEntry: () -> Unit,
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

    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = mountedIds.indexOf(from.key)
        val toIndex = mountedIds.indexOf(to.key)
        if (fromIndex != -1 && toIndex != -1) onMoveEntry(fromIndex, toIndex)
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                bottom = Dimens.fabClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            presetEntryItems(
                name = name,
                entries = entries,
                mounted = mounted,
                unmounted = unmounted,
                reorderableState = reorderableState,
                onNameChange = onNameChange,
                onEntryClick = onEntryClick,
                onToggleEntry = onToggleEntry,
                onMountEntry = onMountEntry,
                onUnmountEntry = onUnmountEntry,
                onDeleteEntry = onDeleteEntry,
            )
        }
        AddEntryToolbar(
            mountedCount = mounted.size,
            onCreateEntry = onCreateEntry,
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = Dimens.spacingL),
        )
    }
}

/** 条目列表 item 块（2026-09-26 ④ A批拆包自 PresetEntriesTab，原样平移）：名称头 → 挂载组头 →
 *  挂载条目（拖拽把手）→ 空提示 → 未挂载组头+条目。 */
private fun LazyListScope.presetEntryItems(
    name: String,
    entries: List<PresetEntry>,
    mounted: List<PresetEntry>,
    unmounted: List<PresetEntry>,
    reorderableState: ReorderableLazyListState,
    onNameChange: (String) -> Unit,
    onEntryClick: (Int) -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onMountEntry: (String) -> Unit,
    onUnmountEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    item(key = KeyNameField) {
        EditorTextField(
            label = stringResource(R.string.preset_name_field),
            value = name,
            onValueChange = onNameChange,
        )
    }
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
            // 区内 in-flow 空态提示（名称头/组头恒在上方，不适用整页双轴居中标准）：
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

/** 底部悬浮「添加条目」：列表在顶展开文字、滚离收起；点击后滚到新卡位（挂载数+2 = 名称头+挂载组头偏移）。 */
@Composable
private fun AddEntryToolbar(
    mountedCount: Int,
    onCreateEntry: () -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // 列表在顶 → 创建按钮展开文字；滚离顶部 → 收起（对齐世界书条目页签）
    val atTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }
    BottomCreateToolbar(
        text = stringResource(R.string.preset_add_entry),
        onClick = {
            onCreateEntry()
            // 对齐 MR：滚动定位由「添加条目」点击事件触发（MR 同款在 addEntry 点击回调里
            // scrollToItem），首次进页的异步加载不会误触发。目标 index = 挂载数 + 2：
            // 名称头(0) + 挂载组头(1) 偏移，此刻 mounted 还是新增前的值，新卡恰落挂载区末尾。
            scope.launch { listState.animateScrollToItem(mountedCount + 2) }
        },
        expanded = atTop,
        modifier = modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun PresetEntriesTabPreview() {
    MineChatTheme {
        PresetEntriesTab(
            name = "默认预设",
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
