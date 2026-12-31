package com.mine.mio.core.color

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ColorSource
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme

/**
 * Android 端 L1 独立色彩源唯一实现：
 * 整合 Android 12+ 系统动态取色、5 套内置预设色板、自定义冻结色板与扩展/代码高亮基线，
 * 产出只读 [BaseColorInput] 供 `StylePack.resolveColors` 消费。
 */
object AndroidColorSource : ColorSource {
    override fun resolveBaseColorInput(
        context: Context?,
        themeId: String,
        customThemes: List<CustomTheme>,
        dynamicColor: Boolean,
        isDark: Boolean,
        inkPackId: String,
    ): BaseColorInput {
        val scheme = resolveBaseScheme(
            context = context,
            themeId = themeId,
            customThemes = customThemes,
            dynamicColor = dynamicColor,
            isDark = isDark,
        )
        val extend = if (isDark) darkExtendColors() else lightExtendColors()
        val resolvedText = textColors(scheme, extend)
        val codeHighlight = if (isDark) {
            darkCodeHighlightColors(bodyText = scheme.onSurface)
        } else {
            lightCodeHighlightColors(bodyText = scheme.onSurface)
        }
        val flow = if (isDark) darkFlowColors() else lightFlowColors()
        val ink = resolveBuiltInInkPack(inkPackId)
        return BaseColorInput(
            scheme = scheme,
            textColors = resolvedText,
            extendColors = extend,
            codeHighlightColors = codeHighlight,
            flow = flow,
            ink = ink,
            isDark = isDark,
        )
    }

    private fun resolveBaseScheme(
        context: Context?,
        themeId: String,
        customThemes: List<CustomTheme>,
        dynamicColor: Boolean,
        isDark: Boolean,
    ): ColorScheme {
        if (dynamicColor && context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        PresetThemes.find { it.id == themeId }?.let { return it.getColorScheme(isDark) }
        customThemes.find { it.id == themeId }?.frozenColorScheme(isDark)?.let { return it }
        // 仅在 L1 输入解码层对损坏/下线存档 themeId 显式回落至主预设 Claude
        return PresetThemes.first().getColorScheme(isDark)
    }
}
