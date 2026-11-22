package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.PageLayoutMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.SurfaceStyleMode
import com.mine.minechat.feature.settings.R

// 侧边栏模式两档：覆盖 → 挤压（覆盖默认）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)

// 页面材质三档：纯色 → 质感 → 玻璃（质感默认）
private val SurfaceStyleSlideOrder = listOf(
    SurfaceStyleMode.Plain,
    SurfaceStyleMode.Texture,
    SurfaceStyleMode.Glass,
)

// 导航模式两档：简洁 → 进阶（简洁默认）
private val PageLayoutSlideOrder = listOf(
    PageLayoutMode.Simple,
    PageLayoutMode.Advanced,
)

// 「页面材质」三选一滑动胶囊：纯色 → 质感 → 玻璃
@Composable
internal fun SurfaceStyleModeChip(
    current: SurfaceStyleMode,
    onSelect: (SurfaceStyleMode) -> Unit,
) {
    SlideSelectChip(
        order = SurfaceStyleSlideOrder,
        current = current,
        onSelect = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    SurfaceStyleMode.Plain -> R.string.settings_item_surface_style_plain
                    SurfaceStyleMode.Texture -> R.string.settings_item_surface_style_texture
                    SurfaceStyleMode.Glass -> R.string.settings_item_surface_style_glass
                },
            )
        },
    )
}

// 「导航模式」二选一滑动胶囊：简洁 → 进阶
@Composable
internal fun PageLayoutModeChip(
    current: PageLayoutMode,
    onSelect: (PageLayoutMode) -> Unit,
) {
    SlideSelectChip(
        order = PageLayoutSlideOrder,
        current = current,
        onSelect = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    PageLayoutMode.Simple -> R.string.settings_item_layout_page_mode_simple
                    PageLayoutMode.Advanced -> R.string.settings_item_layout_page_mode_advanced
                },
            )
        },
    )
}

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
