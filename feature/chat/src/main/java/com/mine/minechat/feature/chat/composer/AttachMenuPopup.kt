package com.mine.minechat.feature.chat.composer

import androidx.collection.intListOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val attachMenuWidth = 360.dp
private val attachMenuCorner = 20.dp
private val attachMenuPosition = MenuAnchorPosition.Custom(
    xCandidates = { intListOf((windowSize.width - menuSize.width) / 2) },
    yCandidates = { intListOf(anchorBounds.top - menuSize.height, anchorBounds.bottom) },
)

// 宿主 AttachSheet 的 AppPopover 管理外点/返回；本窗只展示入口，不取得输入焦点。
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
    val position = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
        dropdownMenuAnchorPosition = attachMenuPosition,
    )
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        popupPositionProvider = position,
        properties = PopupProperties(
            focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false,
        ),
    ) {
        Box(Modifier.width(attachMenuWidth).surface(style, RoundedCornerShape(attachMenuCorner), hazeState)) {
            AttachSheetMain(onCamera, onGallery, onFile, onInApp)
        }
    }
}
