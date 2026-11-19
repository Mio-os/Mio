package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.MorphPopup
import com.mine.minechat.core.designsystem.component.MorphPopupAlignment
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import dev.chrisbanes.haze.HazeState

private val attachMenuMaxWidth = 300.dp
private val attachMenuScreenInset = 24.dp
private val attachMenuCorner = 20.dp

// 底部胶囊单击附件菜单：从底部胶囊位置同窗流式展开、保留毛玻璃/颗粒/描边，关闭时回缩进胶囊。
@Composable
internal fun AttachMenuPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    hazeState: HazeState?,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onInApp: () -> Unit,
) {
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    val maxWidth = minOf(
        attachMenuMaxWidth,
        (LocalConfiguration.current.screenWidthDp.dp - attachMenuScreenInset * 2).coerceAtLeast(0.dp),
    )
    MorphPopup(
        expanded = expanded,
        onDismiss = onDismiss,
        alignment = MorphPopupAlignment.CenterHorizontal,
        preferAbove = true,
        hideAnchorWhileOpen = false,
        cornerRadius = attachMenuCorner,
        surfaceStyle = style,
        hazeState = hazeState,
        anchorRectOverride = LocalHomeZoomAnchor.current?.pillRect,
        anchor = {},
    ) {
        Box(Modifier.widthIn(max = maxWidth)) {
            AttachSheetMain(onCamera, onGallery, onFile, onInApp)
        }
    }
}
