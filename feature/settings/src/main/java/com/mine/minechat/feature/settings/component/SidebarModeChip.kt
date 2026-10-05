package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R

// 滑动两档从左到右：覆盖 → 挤压（覆盖默认，居中）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)

/**
 * 「侧边栏模式」二选一滑动胶囊（两档）：覆盖 → 挤压，覆盖默认居中。
 * 拖拽 / 震动 / 吸附 / 缩放行为见 [SlideSelectChip]（三只胶囊共用基座）。
 */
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
