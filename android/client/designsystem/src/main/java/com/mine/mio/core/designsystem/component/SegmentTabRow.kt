package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 公共分段页签唯一 A 类门面：容器与轨道视觉 100% 委托当前 StylePack 的 controlRenderer.SegmentTabRow。
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = DefaultVisibleTabs,
    position: State<Float>? = null,
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    glassBackdrop: Backdrop? = null,
) {
    LocalMioStyleKit.current.controlRenderer.SegmentTabRow(
        tabs = tabs,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        maxVisible = maxVisible,
        position = position,
        onPositionDrag = onPositionDrag,
        onPositionDragEnd = onPositionDragEnd,
        glassBackdrop = glassBackdrop,
    )
}

@Preview(showBackground = true)
@Composable
private fun SegmentTabRowPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(MaterialTheme.mioSpacing.l)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(tabs = listOf("内容", "关键字", "激活"), selected = selected, onSelect = { selected = it })
        }
    }
}
