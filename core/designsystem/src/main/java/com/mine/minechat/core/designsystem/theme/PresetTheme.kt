package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import com.mine.minechat.core.designsystem.theme.preset.BrandPreset
import com.mine.minechat.core.designsystem.theme.preset.ClaudePreset

/**
 * 预设主题模板：一个主题 = id + 显示名 + 亮/暗两套 ColorScheme。
 * 加新主题 = 在 preset/ 下建一个文件 + 在 [PresetThemes] 里加一行。
 */
data class PresetTheme(
    val id: String,
    val name: @Composable () -> Unit,
    val standardLight: ColorScheme,
    val standardDark: ColorScheme,
) {
    fun getColorScheme(dark: Boolean): ColorScheme = if (dark) standardDark else standardLight
}

/** 全部预设主题 */
val PresetThemes by lazy {
    listOf(
        BrandPreset,
        ClaudePreset,
    )
}