package com.mine.minechat.core.designsystem.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.model.FontSettings

// 预设组使用平台字族或内置字体；自定义组按文件的实际字形覆盖选择。
data class PresetFontGroup(
    val id: String,
    // 组名（字符串资源），UI 侧 stringResource 取文案
    @StringRes val nameRes: Int,
    // 英文槽；null = 该脚本回退系统默认
    val latin: FontFamily?,
    // 中文槽；null = 该脚本回退系统默认
    val cjk: FontFamily?,
) {
    val family: FontFamily
        get() = latin ?: cjk ?: FontFamily.Default
}

// 等宽代码字体（仅拉丁字形，中文走系统回退）
val JetBrainsMono by lazy { FontFamily(Font(R.font.jetbrains_mono)) }

// 全部预设字体组（顺序即设置页展示顺序，首个为系统默认）
val PresetFontGroups by lazy {
    listOf(
        PresetFontGroup(
            id = FontSettings.DEFAULT_FONT_GROUP_ID,
            nameRes = R.string.font_name_default,
            latin = FontFamily.Default,
            cjk = FontFamily.Default,
        ),
        PresetFontGroup(
            id = "serif",
            nameRes = R.string.font_name_serif,
            latin = FontFamily.Serif,
            cjk = FontFamily.Serif,
        ),
        PresetFontGroup(
            id = "monospace",
            nameRes = R.string.font_name_monospace,
            latin = JetBrainsMono,
            cjk = null, // 无 CJK 等宽字体，中文回退系统默认
        ),
    )
}

@Composable
fun rememberSelectedTextFonts(settings: FontSettings): CustomTextFonts {
    val preset = PresetFontGroups.firstOrNull { it.id == settings.fontGroupId }
    if (preset != null) return remember(preset) { CustomTextFonts.preset(preset.family) }
    val group = settings.customFontGroups.firstOrNull { it.id == settings.fontGroupId } ?: return CustomTextFonts.System
    return rememberCustomFonts(group.latinPath, group.cjkPath)
}
