package com.mine.mio.core.designsystem.theme.style

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono

private val DefaultShapeSmallCorner = 8.dp
private val DefaultShapeLargeCorner = 16.dp
internal const val DefaultColorTransitionMs = 360
internal const val DefaultPressScaleFactor = 0.97f
internal val DefaultPressHardOffset = 2.dp
private const val DefaultNavBackgroundScale = 0.7f

/**
 * 6 语义角色形状契约（支持任意 Compose [Shape]，并可映射至 Material3 [Shapes] 及切片圆角策略）。
 */
@Immutable
data class StyleShapeTokens(
    val container: Shape = RoundedCornerShape(Dimens.cardGroupCorner),
    val control: Shape = RoundedCornerShape(Dimens.editorFieldCorner),
    val pill: Shape = CircleShape,
    val avatar: Shape = CircleShape,
    val bubble: Shape = RoundedCornerShape(DefaultShapeLargeCorner),
    val overlay: Shape = RoundedCornerShape(DefaultShapeLargeCorner),
    val materialExtraSmall: CornerBasedShape = RoundedCornerShape(Dimens.radiusXs),
    val materialSmall: CornerBasedShape = RoundedCornerShape(DefaultShapeSmallCorner),
    val materialMedium: CornerBasedShape = RoundedCornerShape(Dimens.editorFieldCorner),
    val materialLarge: CornerBasedShape = RoundedCornerShape(DefaultShapeLargeCorner),
    val materialExtraLarge: CornerBasedShape = RoundedCornerShape(Dimens.cardGroupCorner),
    val sliceShape: (openTop: Boolean, openBottom: Boolean) -> Shape = { openTop, openBottom ->
        defaultSliceShape(bubble, openTop, openBottom)
    },
) {
    fun toMaterialShapes(): Shapes = Shapes(
        extraSmall = materialExtraSmall,
        small = materialSmall,
        medium = materialMedium,
        large = materialLarge,
        extraLarge = materialExtraLarge,
    )

    fun bubbleSlice(openTop: Boolean = false, openBottom: Boolean = false): Shape =
        sliceShape(openTop, openBottom)
}

internal fun defaultSliceShape(
    base: Shape,
    openTop: Boolean,
    openBottom: Boolean,
): Shape {
    if (!openTop && !openBottom) return base
    if (base is CornerBasedShape) {
        return base.copy(
            topStart = if (openTop) ZeroCornerSize else base.topStart,
            topEnd = if (openTop) ZeroCornerSize else base.topEnd,
            bottomEnd = if (openBottom) ZeroCornerSize else base.bottomEnd,
            bottomStart = if (openBottom) ZeroCornerSize else base.bottomStart,
        )
    }
    return base
}

internal fun MioStyleShapes.toStyleShapeTokens(): StyleShapeTokens = StyleShapeTokens(
    container = shapeFor(groupOuterCorner),
    control = shapeFor(mediumCorner),
    pill = CircleShape,
    avatar = CircleShape,
    bubble = shapeFor(largeCorner),
    overlay = shapeFor(largeCorner),
    materialExtraSmall = RoundedCornerShape(xsCorner),
    materialSmall = RoundedCornerShape(smallCorner),
    materialMedium = RoundedCornerShape(mediumCorner),
    materialLarge = RoundedCornerShape(largeCorner),
    materialExtraLarge = RoundedCornerShape(groupOuterCorner),
    sliceShape = { openTop, openBottom ->
        defaultSliceShape(shapeFor(largeCorner), openTop, openBottom)
    },
)

/**
 * 1 包 1 字体排版契约：当前 UI 风格包统一决定全应用 UI 与正文主字体及代码等宽字体。
 */
@Immutable
data class StyleTypographyTokens(
    val fontFamily: FontFamily = FontFamily.SansSerif,
    val codeFontFamily: FontFamily = JetBrainsMono,
    val useExpressiveTypography: Boolean = false,
)

enum class MotionParadigm { Smooth, Expressive, Stepped, Instant }

@Immutable
sealed interface PressFeedback {
    @Immutable
    data class Scale(val factor: Float = DefaultPressScaleFactor) : PressFeedback

    @Immutable
    data object FlipInset : PressFeedback

    @Immutable
    data class HardOffset(
        val dx: Dp = DefaultPressHardOffset,
        val dy: Dp = DefaultPressHardOffset,
    ) : PressFeedback

    @Immutable
    data object InvertFlash : PressFeedback

    @Immutable
    data object None : PressFeedback
}

/**
 * 开放式页面转场契约：
 * - [push]：前进推栈（新页进入 + 旧页退场）
 * - [pop]：返回弹栈 / 预测式返回
 * - [fade]：根页 / 纯淡入淡出
 */
@Immutable
data class StyleNavTransitions(
    val push: ContentTransform = DefaultPushTransition,
    val pop: ContentTransform = DefaultPopTransition,
    val fade: ContentTransform = DefaultFadeTransition,
) {
    companion object {
        val DefaultPushTransition: ContentTransform =
            slideInHorizontally { it } togetherWith
                slideOutHorizontally { -it / 2 } + scaleOut(targetScale = DefaultNavBackgroundScale) + fadeOut()

        val DefaultPopTransition: ContentTransform =
            slideInHorizontally { -it / 2 } + scaleIn(initialScale = DefaultNavBackgroundScale) + fadeIn() togetherWith
                slideOutHorizontally { it }

        val DefaultFadeTransition: ContentTransform = fadeIn() togetherWith fadeOut()

        val Standard: StyleNavTransitions = StyleNavTransitions()

        val Instant: StyleNavTransitions = StyleNavTransitions(
            push = EnterTransition.None togetherWith ExitTransition.None,
            pop = EnterTransition.None togetherWith ExitTransition.None,
            fade = EnterTransition.None togetherWith ExitTransition.None,
        )

        /** 零视觉时长载体：不产生像素变化，只按统一时长撑满转场时钟（如 chat ↔ home 缩放容器）。 */
        fun durationCarrier(durationMillis: Int): ContentTransform {
            val carrierSpec = tween<Float>(durationMillis = durationMillis.coerceAtLeast(0), easing = LinearEasing)
            return scaleIn(initialScale = 1f, animationSpec = carrierSpec) togetherWith
                scaleOut(targetScale = 1f, animationSpec = carrierSpec)
        }
    }
}

@Immutable
data class StyleMotionTokens(
    val paradigm: MotionParadigm = MotionParadigm.Smooth,
    val pressFeedback: PressFeedback = PressFeedback.Scale(),
    val colorTransitionMs: Int = DefaultColorTransitionMs,
    val navTransitions: StyleNavTransitions = StyleNavTransitions.Standard,
) {
    init {
        require(colorTransitionMs >= 0) { "colorTransitionMs must be >= 0 (was $colorTransitionMs)" }
    }

    /**
     * 按动效范式与系统减动效偏好解析生效的页面转场规范：
     * [MotionParadigm.Instant] 或 [reducedMotion] 为 true 时严格返回 [StyleNavTransitions.Instant]
     * （`EnterTransition.None` / `ExitTransition.None` 零动画直切）。
     */
    fun resolveNavTransitions(reducedMotion: Boolean = false): StyleNavTransitions =
        if (reducedMotion || paradigm == MotionParadigm.Instant) {
            StyleNavTransitions.Instant
        } else {
            navTransitions
        }
}

/**
 * 开放式 StylePack 完整设计 Token 刻度集合。
 */
@Immutable
data class StylePackTokens(
    val shapes: StyleShapeTokens = StyleShapeTokens(),
    val geometry: MioStyleShapes = MioStyleShapes(
        smallCorner = DefaultShapeSmallCorner,
        mediumCorner = Dimens.editorFieldCorner,
        largeCorner = DefaultShapeLargeCorner,
        groupOuterCorner = Dimens.cardGroupCorner,
        groupInnerCorner = Dimens.cardGroupInnerCorner,
        groupItemSpacing = Dimens.cardGroupItemSpacing,
    ),
    val spacing: MioStyleSpacing = MioStyleSpacing(),
    val icons: MioStyleIcons = MioStyleIcons(),
    val controls: MioStyleControls = MioStyleControls(),
    val borders: MioStyleBorders = MioStyleBorders(),
    val typography: StyleTypographyTokens = StyleTypographyTokens(),
    val motion: StyleMotionTokens = StyleMotionTokens(),
)
