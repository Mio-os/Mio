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
import kotlin.math.floor

private const val SteppedFrameCount = 4
private const val SteppedSpringFallbackMillis = 160
private const val ExpressiveDampingScale = 0.85f
private const val ExpressiveMinDamping = 0.45f

private val SteppedEasing: Easing = Easing { fraction ->
    if (fraction >= 1f) 1f else floor(fraction.coerceAtLeast(0f) * SteppedFrameCount) / SteppedFrameCount
}

/** 当前生效风格包的唯一形状刻度（几何圆角、`shapeFor` 与 6 语义角色 `pill` / `control` / `container` / `avatar` / `bubble` / `overlay`）。 */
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
 * 遵守 [MotionParadigm] 与 [reducedMotion] 的补间规格工厂：
 * - `Instant` / `reducedMotion` / 非正时长：退化为 `snap()`（零时长零延迟直达）；
 * - `Stepped`：按离散帧阶梯量化进度，严禁连续平滑插值；
 * - `Smooth` / `Expressive`：返回真实 `tween(...)`。
 */
fun <T> StyleMotionTokens.tweenSpec(
    durationMillis: Int,
    delayMillis: Int = 0,
    easing: Easing = FastOutSlowInEasing,
    reducedMotion: Boolean = false,
): FiniteAnimationSpec<T> = when {
    reducedMotion || paradigm == MotionParadigm.Instant || durationMillis <= 0 -> snap()
    paradigm == MotionParadigm.Stepped -> tween(
        durationMillis = durationMillis,
        delayMillis = delayMillis,
        easing = SteppedEasing,
    )
    else -> tween(durationMillis = durationMillis, delayMillis = delayMillis, easing = easing)
}

/**
 * 遵守 [MotionParadigm] 与 [reducedMotion] 的弹簧规格工厂：
 * - `Instant` / `reducedMotion`：退化为 `snap()`（零时长零延迟直达）；
 * - `Stepped`：转为离散步进 `tween`，避免平滑弹性插值；
 * - `Expressive`：按表现力系数适度降低阻尼比；
 * - `Smooth`：保持调用方弹簧参数。
 */
fun <T> StyleMotionTokens.springSpec(
    dampingRatio: Float = Spring.DampingRatioNoBouncy,
    stiffness: Float = Spring.StiffnessMedium,
    visibilityThreshold: T? = null,
    reducedMotion: Boolean = false,
): FiniteAnimationSpec<T> = when {
    reducedMotion || paradigm == MotionParadigm.Instant -> snap()
    paradigm == MotionParadigm.Stepped -> tween(
        durationMillis = SteppedSpringFallbackMillis,
        easing = SteppedEasing,
    )
    paradigm == MotionParadigm.Expressive -> spring(
        dampingRatio = (dampingRatio * ExpressiveDampingScale).coerceAtLeast(minOf(dampingRatio, ExpressiveMinDamping)),
        stiffness = stiffness,
        visibilityThreshold = visibilityThreshold,
    )
    else -> spring(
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

/** 内部默认 Smooth 动效令牌（供 designsystem 内部弹簧基准时长推导消费，避免组件层直接实例化 StyleMotionTokens）。 */
internal val DefaultSmoothMotionTokens: StyleMotionTokens = StyleMotionTokens(
    paradigm = MotionParadigm.Smooth,
    pressFeedback = PressFeedback.Scale(),
    colorTransitionMs = DefaultColorTransitionMs,
    navTransitions = StyleNavTransitions.Standard,
)

/** 内部标准 Smooth 翻页落定补间规格（供 designsystem 翻页器在非 Instant 路径消费，禁止业务层直构匿名 StyleMotionTokens）。 */
internal fun defaultTabPagerScrollSpec(durationMillis: Int): FiniteAnimationSpec<Float> =
    tween(durationMillis = durationMillis, easing = FastOutSlowInEasing)
