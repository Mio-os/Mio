package com.mine.minechat.core.designsystem.theme

import androidx.annotation.StringRes
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.model.FontSettings

/**
 * 预设字体组：一个组 = 「英文槽 + 中文槽」两个字体（各含中文/英文诉求），合成一个 FontFamily。
 * 合成规则：英文槽优先、中文槽回退；两槽都空即系统默认。
 *   - 平台家族（Default/Serif/Monospace）无法按字形做真实混排，故「英文槽优先」简化为：英文槽存在即取英文槽，
 *     中文字形走系统回退；「中文 A、英文 B」的 Font 级混排留给后续自定义字体组（导入 .ttf 时用 Font 级合并）。
 * 加新预设 = 在 [PresetFontGroups] 里加一行。
 */
data class PresetFontGroup(
    val id: String,
    /** 组名（字符串资源），UI 侧直接 stringResource(nameRes) 取文案 */
    @StringRes val nameRes: Int,
    /** 英文槽；null = 该脚本回退系统默认 */
    val latin: FontFamily?,
    /** 中文槽；null = 该脚本回退系统默认 */
    val cjk: FontFamily?,
) {
    val family: FontFamily
        get() = latin ?: cjk ?: FontFamily.Default
}

/** 等宽代码字体（仅拉丁字形，中文走系统回退）。 */
val JetBrainsMono by lazy { FontFamily(Font(R.font.jetbrains_mono)) }

/** 全部预设字体组（顺序即设置页展示顺序，首个为系统默认）。 */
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

fun findPresetFontGroup(id: String): PresetFontGroup =
    PresetFontGroups.find { it.id == id } ?: PresetFontGroups.first()