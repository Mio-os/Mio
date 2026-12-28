package com.mine.mio.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.resolveEffectiveEffectPreferences
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ThemeSettings

/**
 * Mio 双根宿主唯一同源注入入口（`MainActivity` 与 `PetTheme` 共调）：
 * 统一执行 `StyleResolver.resolve`，注入 `LocalMioStyleKit`、`LocalSurfaceEngine`、
 * `LocalEffectiveEffectPreferences`、`LocalBodyFonts` 与 `MioTheme`，彻底消除双根漂移。
 */
@Composable
fun ProvideMioStyleHost(
    themeSettings: ThemeSettings = ThemeSettings(),
    effectSettings: EffectSettings = EffectSettings(),
    fontSettings: FontSettings = FontSettings(),
    isDark: Boolean = when (themeSettings.colorMode) {
        ColorMode.System -> isSystemInDarkTheme()
        ColorMode.Light -> false
        ColorMode.Dark -> true
    },
    allowGlass: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val registryRevision by StylePackRegistry.revision.collectAsState()
    val pack = remember(effectSettings.styleKitId, registryRevision) {
        StylePackRegistry.resolve(effectSettings.styleKitId)
    }
    val rawTuning = remember(effectSettings.tuningByStyleKit, pack.id) {
        effectSettings.tuningByStyleKit[pack.id].orEmpty()
    }
    val resolved = remember(
        context,
        themeSettings.themeId,
        themeSettings.customThemes,
        themeSettings.dynamicColor,
        isDark,
        pack,
        rawTuning,
        allowGlass,
    ) {
        val baseScheme = resolveBaseColorScheme(
            context = context,
            themeId = themeSettings.themeId,
            customThemes = themeSettings.customThemes,
            darkTheme = isDark,
            dynamicColor = themeSettings.dynamicColor,
        )
        val baseExtend = if (isDark) darkExtendColors() else lightExtendColors()
        StyleResolver.resolve(
            pack = pack,
            rawTuning = rawTuning,
            baseScheme = baseScheme,
            extendColors = baseExtend,
            isDark = isDark,
            allowGlass = allowGlass,
        )
    }
    val effectiveEffects = remember(effectSettings, pack.suspensions) {
        resolveEffectiveEffectPreferences(
            effectSettings = effectSettings,
            suspensions = pack.suspensions,
        )
    }
    val bodyFonts = rememberStylePackBodyFonts(
        fontFamily = pack.tokens.typography.fontFamily,
        fontSettings = fontSettings,
    )

    MioTheme(
        themeId = themeSettings.themeId,
        darkTheme = isDark,
        dynamicColor = themeSettings.dynamicColor,
        customThemes = themeSettings.customThemes,
        scrollBounce = effectiveEffects.scrollBounce,
        styleKit = pack,
        tuning = resolved.sanitizedTuning,
        allowGlass = allowGlass,
        resolvedStylePack = resolved,
    ) {
        CompositionLocalProvider(
            LocalEffectiveEffectPreferences provides effectiveEffects,
            LocalBodyFonts provides bodyFonts,
            content = content,
        )
    }
}
