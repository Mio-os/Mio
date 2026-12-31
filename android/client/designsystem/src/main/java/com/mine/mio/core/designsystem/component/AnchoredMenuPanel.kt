package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import dev.chrisbanes.haze.HazeState

/**
 * 居中锚定菜单浮层唯一 A 类收口门面：
 * 视觉渲染 100% 派发至 `LocalMioStyleKit.current.compositeRenderer.AnchoredMenuPanel`。
 */
@Composable
fun AnchoredMenuPanel(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    fixedHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.AnchoredMenuPanel(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        hazeState = hazeState,
        fixedHeight = fixedHeight,
        content = content,
    )
}
