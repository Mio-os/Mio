package com.mine.mio.core.designsystem.theme

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings

/**
 * 预设配色目录条目（配置期展示元数据 + 亮/暗 48 槽原型色板）。
 */
@Immutable
data class PresetColorEntry(
    val id: String,
    @param:StringRes val nameResId: Int,
    val standardLight: ColorScheme,
    val standardDark: ColorScheme,
) {
    fun getColorScheme(dark: Boolean): ColorScheme = if (dark) standardDark else standardLight
}

/**
 * 配置期只读色彩目录门面（由 `:client:color` 实现并由 `:app` 装配注入）：
 * 严格限定仅由外观设置与自定义主题编辑器白名单调用，普通业务 UI 禁止触达。
 */
interface ColorCatalogFacade {
    fun presets(): List<PresetColorEntry>

    fun findPreset(id: String): PresetColorEntry?

    fun bakeCustomTheme(theme: CustomTheme): CustomTheme

    fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean): ColorScheme?

    fun decodeSchemeArgb(argbList: List<Long>): ColorScheme

    fun encodeSchemeArgb(scheme: ColorScheme): List<Long>

    fun resolveBaseColorInput(
        context: Context?,
        themeSettings: ThemeSettings,
        isDark: Boolean,
    ): BaseColorInput
}
