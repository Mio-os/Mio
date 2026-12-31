package com.mine.mio.core.color

import android.content.Context
import androidx.compose.material3.ColorScheme
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPresetImportResult
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings

/**
 * Android 端 L1 配置期只读色彩目录门面实现（供 `:app` 装配并经 Koin 注入至设置页白名单）。
 */
object AndroidColorCatalogFacade : ColorCatalogFacade {
    override fun presets(): List<PresetColorEntry> = PresetThemes

    override fun findPreset(id: String): PresetColorEntry? = PresetThemes.firstOrNull { it.id == id }

    override fun inkPacks(): List<InkPackDefinition> = BuiltInInkPacks

    override fun findInkPack(id: String): InkPackDefinition? = findBuiltInInkPack(id)

    override fun importColorPresetJson(rawJson: String): ColorPresetImportResult =
        parseExternalColorPresetJson(rawJson)

    override fun bakeCustomTheme(theme: CustomTheme): CustomTheme = theme.withBakedSchemes()

    override fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean): ColorScheme? =
        theme.frozenColorScheme(isDark)

    override fun decodeSchemeArgb(argbList: List<Long>): ColorScheme = colorSchemeFromArgbList(argbList)

    override fun encodeSchemeArgb(scheme: ColorScheme): List<Long> = scheme.toArgbList()

    override fun resolveBaseColorInput(
        context: Context?,
        themeSettings: ThemeSettings,
        isDark: Boolean,
        inkPackId: String,
    ): BaseColorInput = AndroidColorSource.resolveBaseColorInput(
        context = context,
        themeSettings = themeSettings,
        isDark = isDark,
        inkPackId = inkPackId,
    )
}
