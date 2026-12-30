package com.mine.mio.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.rememberSystemReducedMotion
import com.mine.mio.core.designsystem.theme.style.IdePreviewStyleFixture
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.ResolvedStylePack
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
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

/** 零时长直切动效方案：在 `MotionParadigm.Instant` 或系统减动效时注入 Material 3 内部控件，彻底消除默认弹簧/渐变泄漏。 */
internal object InstantMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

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

@Composable
fun MioTheme(
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    customThemes: List<CustomTheme> = emptyList(),
    scrollBounce: Boolean = false,
    styleKit: MioStyleKit? = null,
    tuning: Map<String, StyleTuningValue> = emptyMap(),
    allowGlass: Boolean = true,
    resolvedStylePack: ResolvedStylePack? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current
    val usePreviewFixture = inspectionMode && !StyleSystemBootstrap.isInitialized

    LaunchedEffect(context.applicationContext) {
        withContext(Dispatchers.Default) {
            runCatching { prewarmGrainNoiseSource(context.applicationContext) }
        }
    }

    val registryRevision by StylePackRegistry.revision.collectAsState()
    val resolved: ResolvedStylePack = resolvedStylePack ?: run {
        val effectivePack = styleKit ?: if (usePreviewFixture) {
            IdePreviewStyleFixture.previewStylePack(inspectionMode = true)
        } else {
            StylePackRegistry.resolve(StylePackRegistry.primaryPackId)
        }
        remember(
            context, themeId, customThemes, darkTheme, dynamicColor, effectivePack, tuning, allowGlass, usePreviewFixture, registryRevision,
        ) {
            val baseInput = if (usePreviewFixture) {
                IdePreviewStyleFixture.resolveBaseColorInput(isDark = darkTheme, inspectionMode = true)
            } else {
                StyleSystemBootstrap.colorSource.resolveBaseColorInput(
                    context = context,
                    themeId = themeId,
                    customThemes = customThemes,
                    dynamicColor = dynamicColor,
                    isDark = darkTheme,
                )
            }
            StyleResolver.resolve(
                pack = effectivePack,
                rawTuning = tuning,
                baseInput = baseInput,
                allowGlass = allowGlass,
            )
        }
    }

    val activePack = resolved.pack
    val targetScheme = resolved.colors.colorScheme
    val reducedMotion = LocalReducedMotion.current || rememberSystemReducedMotion()
    val transitionMs = if (
        reducedMotion ||
        activePack.suspensions.suspendColorSchemeTransition ||
        activePack.tokens.motion.paradigm == MotionParadigm.Instant
    ) {
        0
    } else {
        activePack.tokens.motion.colorTransitionMs
    }
    val animatedScheme = if (transitionMs <= 0) targetScheme else animatedColorScheme(targetScheme, transitionMs)
    val effectiveStyleColors = if (animatedScheme === targetScheme) {
        resolved.colors
    } else {
        resolved.colors.copy(
            colorScheme = animatedScheme,
            textColors = textColors(animatedScheme, resolved.colors.extendColors),
        )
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
    val currentContent by rememberUpdatedState(content)
    val stableContent = remember { movableContentOf { currentContent() } }

    val isInstantMotion = reducedMotion || activePack.tokens.motion.paradigm == MotionParadigm.Instant
    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalStyleColors provides effectiveStyleColors,
        LocalMioStyleKit provides activePack,
        LocalSurfaceEngine provides surfaceEngine,
        LocalEffectiveEffectPreferences provides fallbackEffectiveEffects,
        LocalMioIconPack provides activePack.iconPack,
        LocalContentColor provides effectiveStyleColors.textColors.primary,
        LocalOverscrollFactory provides overscrollFactory,
        LocalReducedMotion provides reducedMotion,
    ) {
        if (activePack.tokens.motion.paradigm == MotionParadigm.Expressive) {
            MaterialExpressiveTheme(
                colorScheme = animatedScheme,
                motionScheme = if (isInstantMotion) InstantMotionScheme else MotionScheme.expressive(),
                typography = resolvedTypography,
                shapes = shapes,
                content = stableContent,
            )
        } else {
            MaterialTheme(
                colorScheme = animatedScheme,
                motionScheme = if (isInstantMotion) InstantMotionScheme else MotionScheme.standard(),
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
    get() = LocalStyleColors.current.extendColors

val MaterialTheme.mioSpacing: MioStyleSpacing
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.spacing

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
