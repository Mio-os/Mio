package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.feature.settings.R

// 滑动三档从左到右：浅色 → 跟随系统 → 深色（系统居中，默认）
private val SlideOrder = listOf(ColorMode.Light, ColorMode.System, ColorMode.Dark)

/**
 * 颜色模式滑动胶囊（三档）：浅色 → 跟随系统 → 深色，系统居中默认。
 * 拖拽 / 震动 / 吸附 / 缩放行为见 [SlideSelectChip]（三只胶囊共用基座）。
 */
@Composable
internal fun ColorModeChip(
    current: ColorMode,
    onSelect: (ColorMode) -> Unit,
) {
    SlideSelectChip(
        order = SlideOrder,
        current = current,
        onSelect = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    ColorMode.System -> R.string.settings_color_mode_system
                    ColorMode.Light -> R.string.settings_color_mode_light
                    ColorMode.Dark -> R.string.settings_color_mode_dark
                },
            )
        },
    )
}
