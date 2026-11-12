package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R

// 单栏身体（整页记忆页专用）：空态 = 内容区上下居中；非空 = 可拖拽常驻池。
// shown 必须由调用方按该副本自己的页签字号取，页签切换动效的两份副本各拿各的数据。
@Composable
internal fun ColumnScope.MemoryTabBody(
    shown: List<MemoryFile>,
    onFileClick: (MemoryFile) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDragFinished: () -> Unit,
    onFileMore: ((MemoryFile) -> Unit)? = null,
) {
    if (shown.isEmpty()) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.memory_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
            )
        }
    } else {
        // 骨架无框：列表水平边距自管（在 LazyColumn 外，静态收口）
        MemoryReorderableList(
            files = shown,
            onFileClick = onFileClick,
            onMove = onMove,
            onDragFinished = onDragFinished,
            onFileMore = onFileMore,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset),
        )
    }
}
