package com.mine.mio.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.settings.R

// 侧边栏模式两档：覆盖 → 挤压（覆盖默认）
private val SlideOrder = listOf(SidebarMode.Overlay, SidebarMode.Push)

// 「界面风格」骨相选择件：两套及以上内置骨相（经典简洁 ↔ 沉浸悬浮）走滑动切换胶囊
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
