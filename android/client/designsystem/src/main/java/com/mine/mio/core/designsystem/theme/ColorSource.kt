package com.mine.mio.core.designsystem.theme

import android.content.Context
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings

/**
 * L1 独立色彩源抽象契约：由 `:client:color` 实现并在宿主装配层注入 [StyleSystemBootstrap]，
 * 负责将用户的主题配色偏好转化为只读 [BaseColorInput] 喂给当前激活的 `StylePack`。
 */
interface ColorSource {
    fun resolveBaseColorInput(
        context: Context?,
        themeId: String,
        customThemes: List<CustomTheme>,
        dynamicColor: Boolean,
        isDark: Boolean,
        inkPackId: String = InkPackId.STANDARD,
    ): BaseColorInput

    fun resolveBaseColorInput(
        context: Context?,
        themeSettings: ThemeSettings,
        isDark: Boolean,
        inkPackId: String = InkPackId.STANDARD,
    ): BaseColorInput = resolveBaseColorInput(
        context = context,
        themeId = themeSettings.themeId,
        customThemes = themeSettings.customThemes,
        dynamicColor = themeSettings.dynamicColor,
        isDark = isDark,
        inkPackId = inkPackId,
    )
}
