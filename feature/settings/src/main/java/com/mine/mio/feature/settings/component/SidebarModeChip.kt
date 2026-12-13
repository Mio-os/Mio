package com.mine.mio.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.settings.R

// 侧边栏模式两档：覆盖 → 挤压（覆盖默认）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)

// 导航模式两档：简洁 → 进阶（简洁默认）
private val PageLayoutSlideOrder = listOf(
    PageLayoutMode.Simple,
    PageLayoutMode.Advanced,
)

// 「界面风格」骨相选择件：单内置包时克制展示当前启用胶囊，扩充多包后自动启用滑动切换。
@Composable
internal fun StyleKitChip(
    currentId: String,
    onSelect: (String) -> Unit,
) {
    val active = MioStyleKits.resolve(id = currentId)
    val kits = MioStyleKits.builtIn
    if (kits.size <= 1) {
        ValuePill(text = active.label)
    } else {
        SlideSelectChip(
            order = kits.map { it.id },
            current = active.id,
            onSelect = onSelect,
            label = { id -> MioStyleKits.resolve(id = id).label },
        )
    }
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
