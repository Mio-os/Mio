package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import com.mine.mio.core.designsystem.theme.preset.ClaudePreset
import com.mine.mio.core.designsystem.theme.preset.HolstPreset
import com.mine.mio.core.designsystem.theme.preset.IndigoPreset
import com.mine.mio.core.designsystem.theme.preset.InkstonePreset
import com.mine.mio.core.designsystem.theme.preset.PineInkPreset

// 预设主题模板：一个主题 = id + 显示名 + 亮/暗两套 ColorScheme；
// 加新主题 = preset/ 下建文件 + PresetThemes 加一行
data class PresetTheme(
    val id: String,
    val name: @Composable () -> Unit,
    val standardLight: ColorScheme,
    val standardDark: ColorScheme,
) {
    fun getColorScheme(dark: Boolean): ColorScheme = if (dark) standardDark else standardLight
}

// 全部预设主题（首项即默认兜底：Claude，与 PC 桌面端 5 套内置主题保持一致）
val PresetThemes by lazy {
    listOf(
        ClaudePreset,
        HolstPreset,
        PineInkPreset,
        InkstonePreset,
        IndigoPreset,
    )
}