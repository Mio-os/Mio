package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import kotlinx.coroutines.flow.distinctUntilChanged
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** 拖拽中的卡片缩放比（对齐世界书/提供商拖拽反馈）。 */
private const val DraggingScale = 0.95f

/** 行 key：同栏同名唯一（四元组在单栏视图内坍缩为 name，但带上 category 防跨栏复用）。 */
private fun MemoryFile.rowKey(): String = "${category}:${name}"

/**
 * 常驻池可拖拽列表：整卡长按即拖拽（长按阈值后才劫持手势 ⇒ 单击仍进编辑页、行尾 Switch 短按仍切换），
 * 拖拽结束（isAnyItemDragging 下降沿）一次性写回 sortOrder（同提供商/世界书先例）。
 *
 * 自 AssistantMemoryScreen 拆出（守单文件 300 行硬上限）。
 * 列表顺序 = 调用方给的 [files]（VM 已按「常驻在前按 sortOrder / 非常驻在后按名」排好），
 * 组件不排序、只负责渲与拖。
 */
@Composable
internal fun MemoryReorderableList(
    files: List<MemoryFile>,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onTogglePin: ((MemoryFile, Boolean) -> Unit),
    onMove: (Int, Int) -> Unit,
    onDragFinished: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.index, to.index)
    }
    LaunchedEffect(reorderableState) {
        snapshotFlow { reorderableState.isAnyItemDragging }
            .distinctUntilChanged()
            .collect { dragging -> if (!dragging) onDragFinished?.invoke() }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        // 底部避让悬浮页签药丸（骨架规约：宿主滚动容器自持 segmentTabClearance）
        contentPadding = PaddingValues(top = Dimens.spacingM, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(files, key = { it.rowKey() }) { file ->
            ReorderableItem(state = reorderableState, key = file.rowKey()) { isDragging ->
                EntityCard(
                    title = file.name,
                    subtitle = file.description.ifBlank { null },
                    onClick = { onFileClick(file.name, file.category) },
                    trailing = { PinSwitch(file = file, onToggle = onTogglePin) },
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
