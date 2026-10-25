package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R

/**
 * 单栏（单个页签副本）的身体：空态 / 可拖拽常驻池 / 普通卡片列。
 *
 * **[category] 必须由调用方按该副本自己的页签字号决定（2026-10-25 用户逐帧取证）**：
 * 页签切换动效是 `AnimatedContent` 同时跑两份内容，离场副本拿旧字号、进场副本拿新字号——
 * 若两份都按「当前页签」取数，离场那一页会在点击瞬间被换成新页签数据（左→右气泡原地蒸发、
 * 右→左气泡原地冒出，然后才滑空动画）。**数据按页签可寻址是这个动效成立的前提。**
 */
@Composable
internal fun ColumnScope.MemoryTabBody(
    category: MemoryCategory,
    shown: List<MemoryFile>,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onTogglePin: ((MemoryFile, Boolean) -> Unit)?,
    onMove: ((Int, Int) -> Unit)?,
    onDragFinished: (() -> Unit)?,
) {
    if (shown.isEmpty()) {
        // 空态居中（对齐 MCP / 知识库等页；2026-10-22 用户令）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.memory_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    } else if (onMove != null && onTogglePin != null) {
        MemoryReorderableList(
            files = shown,
            onFileClick = onFileClick,
            onTogglePin = onTogglePin,
            onMove = onMove,
            onDragFinished = onDragFinished,
            modifier = Modifier.weight(1f),
        )
    } else {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                // 底部避让悬浮页签药丸（骨架规约：宿主滚动容器自持 segmentTabClearance）
                .padding(top = Dimens.spacingM, bottom = Dimens.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            CardGroup {
                memoryFileItems(files = shown, onFileClick = onFileClick, onTogglePin = onTogglePin)
            }
        }
    }
}
