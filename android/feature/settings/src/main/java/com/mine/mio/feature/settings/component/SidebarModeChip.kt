package com.mine.mio.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.settings.R

// 侧边栏模式两档：覆盖 → 挤压（覆盖默认）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)

// 「侧边栏模式」二选一滑动胶囊：覆盖 → 挤压
@Composable
internal fun SidebarModeChip(
    current: SidebarMode,
    onSelect: (SidebarMode) -> Unit,
) {
    SlideSelectChip(
        order = SlideOrder,
        current = current,
        onSelect = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    SidebarMode.Overlay -> R.string.settings_item_sidebar_mode_overlay
                    SidebarMode.Push -> R.string.settings_item_sidebar_mode_push
                },
            )
        },
    )
}
