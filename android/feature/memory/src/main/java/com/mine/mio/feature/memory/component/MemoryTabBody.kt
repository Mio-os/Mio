package com.mine.mio.feature.memory.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.feature.memory.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines

// 单栏身体（整页记忆页专用）：空态 = 公共 EmptyStateHint（双轴居中 + 嵌套滚动推收大标题）；非空 = 满屏可拖拽常驻池。
// shown 必须由调用方按该副本自己的页签字号取，页签切换动效的两份副本各拿各的数据。
@Composable
internal fun ColumnScope.MemoryTabBody(
    shown: List<MemoryFile>,
    onFileClick: (MemoryFile) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDragFinished: () -> Unit,
    onFileMore: ((MemoryFile) -> Unit)? = null,
    loaded: Boolean = true,
) {
    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = loaded,
        isEmpty = shown.isEmpty(),
        emptyText = stringResource(R.string.memory_empty),
        skeleton = {
            com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
                scrollable = true,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = MaterialTheme.mioBaselines.pageSideInset,
                ),
            )
        },
    ) {
        MemoryReorderableList(
            files = shown,
            onFileClick = onFileClick,
            onMove = onMove,
            onDragFinished = onDragFinished,
            onFileMore = onFileMore,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
