package com.mine.mio.feature.memory.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.model.MemoryFile
import kotlinx.coroutines.flow.drop
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 拖拽中的卡片缩放比
private const val DraggingScale = 0.95f

// 行 key：带上 category 防跨栏复用
private fun MemoryFile.rowKey(): String = "${category}:${name}"

// 全列可拖拽列表：整卡长按即拖拽（单击仍进编辑页），拖拽结束一次性写回 sortOrder。
// 顺序 = 调用方给的 files（VM 已排好），组件不排序、只负责渲与拖。
// onFileClick 带整文件：列表页快照随点击送出，编辑页首帧兜底（对齐工具页 2026-11-06 手法）。
// 常驻开关已移入编辑页（2026-11-10 用户裁定）：行尾只剩三点动作（删除）。
@Composable
internal fun MemoryReorderableList(
    files: List<MemoryFile>,
    onFileClick: (MemoryFile) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragFinished: (() -> Unit)?,
    // 行尾三点 → 动作弹层（删除）；null = 不渲染三点（无删除入口的宿主）
    onFileMore: ((MemoryFile) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.index, to.index)
    }
    LaunchedEffect(reorderableState) {
        snapshotFlow { reorderableState.isAnyItemDragging }
            .drop(1)
            .collect { dragging -> if (!dragging) onDragFinished?.invoke() }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = MaterialTheme.mioBaselines.pageSideInset,
            end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l,
            bottom = MaterialTheme.mioBaselines.segmentTabClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        items(files, key = { it.rowKey() }) { file ->
            ReorderableItem(state = reorderableState, key = file.rowKey()) { isDragging ->
                EntityCard(
                    title = file.name,
                    subtitle = file.description.ifBlank { null },
                    onClick = { onFileClick(file) },
                    onMore = onFileMore?.let { more -> { more(file) } },
                    modifier = Modifier
                        .longPressDraggableHandle()
                        .graphicsLayer {
                            scaleX = if (isDragging) DraggingScale else 1f
                            scaleY = if (isDragging) DraggingScale else 1f
                        },
                )
            }
        }
    }
}
