package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R

// 滑动两档从左到右：覆盖 → 挤压（覆盖默认，居中）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)
private val NavBarSlideOrder = listOf(NavBarMode.Normal, NavBarMode.Glass)

// 「导航栏模式」二选一滑动胶囊：普通 → 玻璃（普通默认）
@Composable
internal fun NavBarModeChip(
    current: NavBarMode,
    onSelect: (NavBarMode) -> Unit,
) {
    SlideSelectChip(
        order = NavBarSlideOrder,
        current = current,
        onSelect = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    NavBarMode.Normal -> R.string.settings_item_nav_bar_mode_normal
                    NavBarMode.Glass -> R.string.settings_item_nav_bar_mode_glass
                },
            )
        },
    )
}

// 「侧边栏模式」二选一滑动胶囊：覆盖 → 挤压，覆盖默认居中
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
