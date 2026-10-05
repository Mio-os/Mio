package com.mine.minechat.feature.worldbook.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BottomCreateToolbar
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SectionLabel
import com.mine.minechat.core.designsystem.component.SwipeDeleteCard
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookEntryListItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

// 拖拽中的卡片缩放比（对齐提供商网格的拖拽反馈）
private val DraggingScale = 0.95f

// 列表中非条目 item 的 key（名称头 / 组头 / 空提示），与条目 id 不冲突
private const val KeyNameField = "header_name"
private const val KeySectionLabel = "label_entries"
private const val KeyEmptyHint = "hint_empty"

/**
 * 详情页主体列表（2026-09-18 页签合并：设置页签删除、名称输入头上移进列表，对齐预设条目页签拓扑）：
 * 名称头 + 「条目」组头 + 条目卡片（长按把手拖拽排序 + 左滑删除 + Switch 启停），
 * 底部悬浮「添加条目」（滚到顶展开文字、滚离顶收起为图标胶囊，对齐 MR）。
 * 拖拽 onMove 用 key → entryIds 解析条目相对下标——列表含名称/组头等非条目项，
 * from.index 带头部偏移不可直接用（对齐 PresetEntriesTab 的 key 解析法）。
 *
 * 2026-09-26 ④ A批拆包：主件只留列表态 + 拖拽 key 解析 + 落库下降沿效应；四个 item 块原样下沉
 * LazyListScope 私有扩展 [worldBookEntryItems]（列表 DSL 规范做法），底部工具栏拆 [AddEntryToolbar]。
 */
@Composable
internal fun WorldBookEntriesTab(
    name: String,
    entries: List<WorldBookEntryListItem>,
    onNameChange: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onCreateEntry: () -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entryIds = entries.map { it.entryId }
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = entryIds.indexOf(from.key)
        val toIndex = entryIds.indexOf(to.key)
        if (fromIndex != -1 && toIndex != -1) onMove(fromIndex, toIndex)
    }

    // 拖拽结束（isAnyItemDragging 下降沿）→ 一次性把最终顺序写回库；drop(1) 跳过进场初值
    LaunchedEffect(reorderableState) {
        snapshotFlow { reorderableState.isAnyItemDragging }
            .distinctUntilChanged()
            .drop(1)
            .collect { dragging ->
                if (!dragging) onDragFinished()
            }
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
            worldBookEntryItems(
                name = name,
                entries = entries,
                reorderableState = reorderableState,
                onNameChange = onNameChange,
                onEntryClick = onEntryClick,
                onToggleEntry = onToggleEntry,
                onDeleteEntry = onDeleteEntry,
            )
        }
        AddEntryToolbar(
            onCreateEntry = onCreateEntry,
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = Dimens.spacingL),
        )
    }
}

/** 条目列表 item 块（2026-09-26 ④ A批拆包自 WorldBookEntriesTab，原样平移）：名称头 → 组头 →
 *  条目卡（拖拽把手 + 左滑删除）→ 空提示。 */
private fun LazyListScope.worldBookEntryItems(
    name: String,
    entries: List<WorldBookEntryListItem>,
    reorderableState: ReorderableLazyListState,
    onNameChange: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    item(key = KeyNameField) {
        EditorTextField(
            label = stringResource(R.string.worldbook_name_field),
            value = name,
            onValueChange = onNameChange,
        )
    }
    item(key = KeySectionLabel) {
        SectionLabel(text = stringResource(R.string.worldbook_section_entries))
    }
    items(entries, key = { it.entryId }) { entry ->
        ReorderableItem(state = reorderableState, key = entry.entryId) { isDragging ->
            SwipeDeleteCard(onDelete = { onDeleteEntry(entry.entryId) }) {
                EntryRowCard(
                    entry = entry,
                    isDragging = isDragging,
                    dragHandleModifier = Modifier.longPressDraggableHandle(),
                    onClick = { onEntryClick(entry.entryId) },
                    onToggle = { enabled -> onToggleEntry(entry.entryId, enabled) },
                )
            }
        }
    }
    if (entries.isEmpty()) {
        item(key = KeyEmptyHint) {
            // 区内 in-flow 空态提示（名称头/组头恒在上方，不适用整页双轴居中标准）：
            // 样式统一走公共 EmptyStateHint（2026-10-02 统一批）
            EmptyStateHint(
                text = stringResource(R.string.worldbook_entries_empty),
                modifier = Modifier.padding(vertical = Dimens.spacingM),
            )
        }
    }
}

/** 底部悬浮「添加条目」：列表在顶展开文字、滚离收起（atTop 派生态仅本件消费，2026-09-26 ④ 随迁）。 */
@Composable
private fun AddEntryToolbar(
    onCreateEntry: () -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    // 列表在顶 → 创建按钮展开文字；滚离顶部 → 收起
    val atTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }
    BottomCreateToolbar(
        text = stringResource(R.string.worldbook_add_entry),
        onClick = onCreateEntry,
        expanded = atTop,
        modifier = modifier,
    )
}

/** 条目卡片：拖拽把手 + 标题/摘要 + 启停 Switch；摘要 = 常驻或关键字数 + 顺序。 */
@Composable
private fun EntryRowCard(
    entry: WorldBookEntryListItem,
    isDragging: Boolean,
    dragHandleModifier: Modifier,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = if (isDragging) DraggingScale else 1f
                scaleY = if (isDragging) DraggingScale else 1f
            },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
    ) {
        Row(
            modifier = Modifier.padding(Dimens.entityCardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
        ) {
            Icon(
                imageVector = AppIcons.Provider_Drag,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = dragHandleModifier,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title.ifBlank { stringResource(R.string.worldbook_entry_untitled) },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.constant) {
                        stringResource(R.string.worldbook_entry_subtitle_constant, entry.sortOrder)
                    } else {
                        stringResource(R.string.worldbook_entry_subtitle_keys, entry.keyCount, entry.sortOrder)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = entry.enabled,
                onCheckedChange = onToggle,
                colors = editorSwitchColors(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorldBookEntriesTabPreview() {
    MineChatTheme {
        WorldBookEntriesTab(
            name = "主线设定集",
            entries = listOf(
                WorldBookEntryListItem("e1", "王城地理", keyCount = 3, constant = false, sortOrder = 0, enabled = true),
                WorldBookEntryListItem("e2", "", keyCount = 0, constant = true, sortOrder = 1, enabled = false),
            ),
            onNameChange = {},
            onEntryClick = {},
            onCreateEntry = {},
            onToggleEntry = { _, _ -> },
            onDeleteEntry = {},
            onMove = { _, _ -> },
            onDragFinished = {},
        )
    }
}
