package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import dev.chrisbanes.haze.HazeState

private val MorphPopupCornerFallback = 20.dp
private val MorphPopupMaxWidth = 320.dp

// 通用「触发态 ↔ 展示态」同窗流式变形弹窗唯一 A 类门面：
// 视觉渲染 100% 派发至 LocalMioStyleKit.current.compositeRenderer.MorphPopup。
@Composable
fun MorphPopup(
    state: AppPopoverState,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    preferAbove: Boolean = false,
    hideAnchorWhileOpen: Boolean = true,
    cornerRadius: Dp = MorphPopupCornerFallback,
    maxWidth: Dp = MorphPopupMaxWidth,
    intrinsicWidth: Boolean = true,
    animateSizeChanges: Boolean = false,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) = MorphPopup(
    state.expanded, state::dismiss, modifier, alignment, preferAbove, hideAnchorWhileOpen,
    cornerRadius, maxWidth, intrinsicWidth, animateSizeChanges, surfaceStyle, hazeState, anchorRectOverride, anchor, menuContent,
)

@Composable
fun MorphPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    preferAbove: Boolean = false,
    hideAnchorWhileOpen: Boolean = true,
    cornerRadius: Dp = MorphPopupCornerFallback,
    maxWidth: Dp = MorphPopupMaxWidth,
    intrinsicWidth: Boolean = true,
    animateSizeChanges: Boolean = false,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.MorphPopup(
        expanded = expanded,
        onDismiss = onDismiss,
        modifier = modifier,
        alignment = alignment,
        preferAbove = preferAbove,
        hideAnchorWhileOpen = hideAnchorWhileOpen,
        cornerRadius = cornerRadius,
        maxWidth = maxWidth,
        intrinsicWidth = intrinsicWidth,
        animateSizeChanges = animateSizeChanges,
        surfaceStyle = surfaceStyle,
        hazeState = hazeState,
        anchorRectOverride = anchorRectOverride,
        anchor = anchor,
        menuContent = menuContent,
    )
}

@Preview(showBackground = true)
@Composable
private fun MorphPopupPreview() {
    MioTheme {
        MorphOverlayHost {
            val state = rememberAppPopoverState()
            MorphPopup(
                state = state,
                anchor = { Text("更多", modifier = Modifier.clickable(onClick = state::toggle)) },
            ) {
                val previewPad = MaterialTheme.mioBaselines.viewportEdgeGap
                Text("操作一", modifier = Modifier.padding(previewPad))
                Text("操作二", modifier = Modifier.padding(previewPad))
            }
        }
    }
}
