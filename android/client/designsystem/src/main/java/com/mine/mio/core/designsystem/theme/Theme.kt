package com.mine.mio.core.designsystem.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.rememberSystemReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.ResolvedStylePack
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.designsystem.theme.style.prewarmGrainNoiseSource
import com.mine.mio.core.designsystem.theme.style.resolveEffectiveEffectPreferences
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalDarkMode = compositionLocalOf { false }

val LocalExtendColors = compositionLocalOf { lightExtendColors() }

@Composable
private fun animatedColorScheme(
    target: ColorScheme,
    durationMs: Int,
): ColorScheme {
    val progress = remember { Animatable(1f) }
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    LaunchedEffect(target, durationMs) {
        if (to != target) {
            from = lerpScheme(from, to, progress.value)
            to = target
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
        }
    }
    return lerpScheme(from, to, progress.value)
}

private fun lerpScheme(a: ColorScheme, b: ColorScheme, t: Float): ColorScheme {
    if (t >= 1f) return b
    if (t <= 0f) return a
    return ColorScheme(
        primary = lerp(a.primary, b.primary, t),
        onPrimary = lerp(a.onPrimary, b.onPrimary, t),
        primaryContainer = lerp(a.primaryContainer, b.primaryContainer, t),
        onPrimaryContainer = lerp(a.onPrimaryContainer, b.onPrimaryContainer, t),
        inversePrimary = lerp(a.inversePrimary, b.inversePrimary, t),
        secondary = lerp(a.secondary, b.secondary, t),
        onSecondary = lerp(a.onSecondary, b.onSecondary, t),
        secondaryContainer = lerp(a.secondaryContainer, b.secondaryContainer, t),
        onSecondaryContainer = lerp(a.onSecondaryContainer, b.onSecondaryContainer, t),
        tertiary = lerp(a.tertiary, b.tertiary, t),
        onTertiary = lerp(a.onTertiary, b.onTertiary, t),
        tertiaryContainer = lerp(a.tertiaryContainer, b.tertiaryContainer, t),
        onTertiaryContainer = lerp(a.onTertiaryContainer, b.onTertiaryContainer, t),
        background = lerp(a.background, b.background, t),
        onBackground = lerp(a.onBackground, b.onBackground, t),
        surface = lerp(a.surface, b.surface, t),
        onSurface = lerp(a.onSurface, b.onSurface, t),
        surfaceVariant = lerp(a.surfaceVariant, b.surfaceVariant, t),
        onSurfaceVariant = lerp(a.onSurfaceVariant, b.onSurfaceVariant, t),
        surfaceTint = lerp(a.surfaceTint, b.surfaceTint, t),
        inverseSurface = lerp(a.inverseSurface, b.inverseSurface, t),
        inverseOnSurface = lerp(a.inverseOnSurface, b.inverseOnSurface, t),
        error = lerp(a.error, b.error, t),
        onError = lerp(a.onError, b.onError, t),
        errorContainer = lerp(a.errorContainer, b.errorContainer, t),
        onErrorContainer = lerp(a.onErrorContainer, b.onErrorContainer, t),
        outline = lerp(a.outline, b.outline, t),
        outlineVariant = lerp(a.outlineVariant, b.outlineVariant, t),
        scrim = lerp(a.scrim, b.scrim, t),
        surfaceBright = lerp(a.surfaceBright, b.surfaceBright, t),
        surfaceDim = lerp(a.surfaceDim, b.surfaceDim, t),
        surfaceContainer = lerp(a.surfaceContainer, b.surfaceContainer, t),
        surfaceContainerHigh = lerp(a.surfaceContainerHigh, b.surfaceContainerHigh, t),
        surfaceContainerHighest = lerp(a.surfaceContainerHighest, b.surfaceContainerHighest, t),
        surfaceContainerLow = lerp(a.surfaceContainerLow, b.surfaceContainerLow, t),
        surfaceContainerLowest = lerp(a.surfaceContainerLowest, b.surfaceContainerLowest, t),
        primaryFixed = lerp(a.primaryFixed, b.primaryFixed, t),
        primaryFixedDim = lerp(a.primaryFixedDim, b.primaryFixedDim, t),
        onPrimaryFixed = lerp(a.onPrimaryFixed, b.onPrimaryFixed, t),
        onPrimaryFixedVariant = lerp(a.onPrimaryFixedVariant, b.onPrimaryFixedVariant, t),
        secondaryFixed = lerp(a.secondaryFixed, b.secondaryFixed, t),
        secondaryFixedDim = lerp(a.secondaryFixedDim, b.secondaryFixedDim, t),
        onSecondaryFixed = lerp(a.onSecondaryFixed, b.onSecondaryFixed, t),
        onSecondaryFixedVariant = lerp(a.onSecondaryFixedVariant, b.onSecondaryFixedVariant, t),
        tertiaryFixed = lerp(a.tertiaryFixed, b.tertiaryFixed, t),
        tertiaryFixedDim = lerp(a.tertiaryFixedDim, b.tertiaryFixedDim, t),
        onTertiaryFixed = lerp(a.onTertiaryFixed, b.onTertiaryFixed, t),
        onTertiaryFixedVariant = lerp(a.onTertiaryFixedVariant, b.onTertiaryFixedVariant, t),
    )
}

internal fun resolveColorScheme(
    themeId: String,
    customThemes: List<CustomTheme>,
    dark: Boolean,
): ColorScheme {
    PresetThemes.find { it.id == themeId }?.let { return it.getColorScheme(dark) }
    customThemes.find { it.id == themeId }?.frozenColorScheme(dark)?.let { return it }
    return PresetThemes.first().getColorScheme(dark)
}

internal fun resolveBaseColorScheme(
    context: Context,
    themeId: String,
    customThemes: List<CustomTheme>,
    darkTheme: Boolean,
    dynamicColor: Boolean,
): ColorScheme = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    else -> resolveColorScheme(themeId, customThemes, darkTheme)
}

@Composable
fun MioTheme(
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    customThemes: List<CustomTheme> = emptyList(),
    scrollBounce: Boolean = false,
    styleKit: MioStyleKit = LocalMioStyleKit.current,
    tuning: Map<String, StyleTuningValue> = emptyMap(),
    allowGlass: Boolean = true,
    resolvedStylePack: ResolvedStylePack? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(context.applicationContext) {
        withContext(Dispatchers.Default) {
            runCatching { prewarmGrainNoiseSource(context.applicationContext) }
        }
    }

    val resolved: ResolvedStylePack = resolvedStylePack ?: remember(
        context, themeId, customThemes, darkTheme, dynamicColor, styleKit, tuning, allowGlass,
    ) {
        val baseScheme = resolveBaseColorScheme(context, themeId, customThemes, darkTheme, dynamicColor)
        val baseExtend = if (darkTheme) darkExtendColors() else lightExtendColors()
        StyleResolver.resolve(
            pack = styleKit,
            rawTuning = tuning,
            baseScheme = baseScheme,
            extendColors = baseExtend,
            isDark = darkTheme,
            allowGlass = allowGlass,
        )
    }

    val activePack = resolved.pack
    val target = resolved.palette.colorScheme
    val extendColors = resolved.palette.extendColors
    val transitionMs = if (activePack.suspensions.suspendColorSchemeTransition) {
        0
    } else {
        activePack.tokens.motion.colorTransitionMs
    }
    val animated = if (transitionMs <= 0) target else animatedColorScheme(target, transitionMs)
    val appTextColors = textColors(animated, extendColors)
    val codeHighlightColors = if (darkTheme) {
        darkCodeHighlightColors(bodyText = target.onSurface)
    } else {
        lightCodeHighlightColors(bodyText = target.onSurface)
    }

    val effectiveScrollBounce = if (activePack.suspensions.suspendScrollBounce) false else scrollBounce
    val fallbackEffectiveEffects = remember(activePack.id, activePack.suspensions, scrollBounce) {
        resolveEffectiveEffectPreferences(
            effectSettings = EffectSettings(
                styleKitId = activePack.id,
                scrollBounce = scrollBounce,
            ),
            suspensions = activePack.suspensions,
        )
    }
    val overscrollFactory = if (effectiveScrollBounce) LocalOverscrollFactory.current else NoOverscrollFactory
    val shapes = remember(activePack.tokens.shapes) { activePack.tokens.shapes.toMaterialShapes() }
    val resolvedTypography = remember(activePack.tokens.typography) {
        buildPackTypography(activePack.tokens.typography)
    }
    val surfaceEngine = remember(resolved) { SurfaceEngine(resolved) }
    val reducedMotion = rememberSystemReducedMotion()
    val currentContent by rememberUpdatedState(content)
    val stableContent = remember { movableContentOf { currentContent() } }

    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalMioStyleKit provides activePack,
        LocalSurfaceEngine provides surfaceEngine,
        LocalEffectiveEffectPreferences provides fallbackEffectiveEffects,
        LocalMioIconPack provides activePack.iconPack,
        LocalExtendColors provides extendColors,
        LocalCodeHighlightColors provides codeHighlightColors,
        LocalTextColors provides appTextColors,
        LocalContentColor provides appTextColors.primary,
        LocalOverscrollFactory provides overscrollFactory,
        LocalReducedMotion provides reducedMotion,
    ) {
        if (activePack.tokens.motion.paradigm == MotionParadigm.Expressive) {
            MaterialExpressiveTheme(
                colorScheme = animated,
                motionScheme = MotionScheme.expressive(),
                typography = resolvedTypography,
                shapes = shapes,
                content = stableContent,
            )
        } else {
            MaterialTheme(
                colorScheme = animated,
                motionScheme = MotionScheme.standard(),
                typography = resolvedTypography,
                shapes = shapes,
                content = stableContent,
            )
        }
    }
}

val MaterialTheme.extendColors: ExtendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current

val MaterialTheme.mioSpacing: MioStyleSpacing
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.spacing

val MaterialTheme.mioShapes: MioStyleShapes
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.shapes

val MaterialTheme.mioIcons: MioStyleIcons
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.icons

val MaterialTheme.mioControls: MioStyleControls
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.controls

val MaterialTheme.mioBorders: MioStyleBorders
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.borders
