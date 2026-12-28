package com.mine.mio.core.designsystem.theme.style

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.designsystem.motion.LocalReducedMotion

/** 当前生效风格包的 6 语义形状刻度（`pill` / `control` / `container` / `avatar` / `bubble` / `overlay`）。 */
val MaterialTheme.mioShapes: StyleShapeTokens
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.tokens.shapes

/** 当前生效风格包的动效令牌（`paradigm` / `pressFeedback` / `colorTransitionMs` / `navTransitions`）。 */
val MaterialTheme.mioMotion: StyleMotionTokens
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.tokens.motion

/** 当前生效风格包的代码/终端等宽字体家族（1 包 1 字体单源入口）。 */
val MaterialTheme.mioCodeFontFamily: FontFamily
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.tokens.typography.codeFontFamily

/**
 * 遵守 `MotionParadigm.Instant` 与 `reducedMotion` 的补间规格工厂：
 * 瞬态或系统减动效时一律退化为 `snap()`（零时长直达）。
 */
fun <T> StyleMotionTokens.tweenSpec(
    durationMillis: Int,
    delayMillis: Int = 0,
    easing: Easing = FastOutSlowInEasing,
    reducedMotion: Boolean = false,
): FiniteAnimationSpec<T> =
    if (reducedMotion || paradigm == MotionParadigm.Instant || durationMillis <= 0) {
        snap()
    } else {
        tween(durationMillis = durationMillis, delayMillis = delayMillis, easing = easing)
    }

/**
 * 遵守 `MotionParadigm.Instant` 与 `reducedMotion` 的弹簧规格工厂：
 * 瞬态或系统减动效时一律退化为 `snap()`（零时长直达）。
 */
fun <T> StyleMotionTokens.springSpec(
    dampingRatio: Float = Spring.DampingRatioNoBouncy,
    stiffness: Float = Spring.StiffnessMedium,
    visibilityThreshold: T? = null,
    reducedMotion: Boolean = false,
): FiniteAnimationSpec<T> =
    if (reducedMotion || paradigm == MotionParadigm.Instant) {
        snap()
    } else {
        spring(
            dampingRatio = dampingRatio,
            stiffness = stiffness,
            visibilityThreshold = visibilityThreshold,
        )
    }

/** 组合树便捷入口：自动合取当前风格包动效范式与 [LocalReducedMotion] 生成补间规格。 */
@Composable
fun <T> mioTween(
    durationMillis: Int,
    delayMillis: Int = 0,
    easing: Easing = FastOutSlowInEasing,
): FiniteAnimationSpec<T> =
    LocalMioStyleKit.current.tokens.motion.tweenSpec(
        durationMillis = durationMillis,
        delayMillis = delayMillis,
        easing = easing,
        reducedMotion = LocalReducedMotion.current,
    )

/** 组合树便捷入口：自动合取当前风格包动效范式与 [LocalReducedMotion] 生成弹簧规格。 */
@Composable
fun <T> mioSpring(
    dampingRatio: Float = Spring.DampingRatioNoBouncy,
    stiffness: Float = Spring.StiffnessMedium,
    visibilityThreshold: T? = null,
): FiniteAnimationSpec<T> =
    LocalMioStyleKit.current.tokens.motion.springSpec(
        dampingRatio = dampingRatio,
        stiffness = stiffness,
        visibilityThreshold = visibilityThreshold,
        reducedMotion = LocalReducedMotion.current,
    )

/** 组合树便捷入口：在 [MotionParadigm.Instant] 或 [LocalReducedMotion] 下归零时长。 */
@Composable
@ReadOnlyComposable
fun mioDurationMillis(durationMillis: Int): Int =
    if (LocalReducedMotion.current || LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant) {
        0
    } else {
        durationMillis.coerceAtLeast(0)
    }
