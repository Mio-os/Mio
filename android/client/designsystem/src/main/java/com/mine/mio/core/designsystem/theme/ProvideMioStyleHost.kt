package com.mine.mio.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.mine.mio.core.designsystem.theme.style.IdePreviewStyleFixture
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.resolveEffectiveEffectPreferences
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ThemeSettings

/**
 * Mio 双根宿主唯一同源注入入口（`MainActivity` 与 `PetTheme` 共调）：
 * 统一从 [StyleSystemBootstrap] 消费 L1 [ColorSource] 与 [StylePackRegistry]，
 * 执行唯一 [StyleResolver.resolve] 并注入 `LocalStyleColors`、`LocalMioStyleKit`、`LocalSurfaceEngine`、
 * `LocalEffectiveEffectPreferences` 与 `LocalBodyFonts`；
 * 仅当 `LocalInspectionMode == true` 且未装配时在 Debug 变体启用 IDE 预览夹具，真实运行期严格 Fail-Fast。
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
    val inspectionMode = LocalInspectionMode.current
    val usePreviewFixture = inspectionMode && !StyleSystemBootstrap.isInitialized
    val registryRevision by StylePackRegistry.revision.collectAsState()

    val pack = remember(effectSettings.styleKitId, registryRevision, usePreviewFixture) {
        if (usePreviewFixture) {
            IdePreviewStyleFixture.previewStylePack(inspectionMode = true)
        } else {
            StylePackRegistry.resolve(effectSettings.styleKitId)
        }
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
        usePreviewFixture,
    ) {
        val baseInput = if (usePreviewFixture) {
            IdePreviewStyleFixture.resolveBaseColorInput(isDark = isDark, inspectionMode = true)
        } else {
            StyleSystemBootstrap.colorSource.resolveBaseColorInput(
                context = context,
                themeSettings = themeSettings,
                isDark = isDark,
            )
        }
        StyleResolver.resolve(
            pack = pack,
            rawTuning = rawTuning,
            baseInput = baseInput,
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
