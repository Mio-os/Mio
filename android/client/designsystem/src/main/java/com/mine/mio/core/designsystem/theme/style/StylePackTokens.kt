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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val ZeroCornerDp = 0.dp
private val ZeroCornerShape: CornerBasedShape = RoundedCornerShape(ZeroCornerDp)
private val MaterialLargeIncreasedCorner = 20.dp
private val MaterialExtraLargeIncreasedCorner = 32.dp
private val MaterialExtraExtraLargeCorner = 48.dp
const val DefaultSansCssFontFamily = "system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif"
const val DefaultMonoCssFontFamily = "ui-monospace, SFMono-Regular, Menlo, Consolas, monospace"
private const val DefaultSerifCssFontFamily = "Georgia, 'Times New Roman', serif"
const val DefaultColorTransitionMs = 360
internal const val DefaultPressScaleFactor = 0.97f
internal val DefaultPressHardOffset = 2.dp
private const val DefaultNavBackgroundScale = 0.7f

@Immutable
private data class DefaultBubbleSliceShape(
    private val base: Shape,
) : (Boolean, Boolean) -> Shape {
    override fun invoke(openTop: Boolean, openBottom: Boolean): Shape =
        defaultSliceShape(base, openTop, openBottom)
}

@Immutable
private data object SharpBubbleSliceShape : (Boolean, Boolean) -> Shape {
    override fun invoke(openTop: Boolean, openBottom: Boolean): Shape = RectangleShape
}

private fun isSharpCornerGeometry(
    xsCorner: Dp,
    smallCorner: Dp,
    mediumCorner: Dp,
    largeCorner: Dp,
    groupOuterCorner: Dp,
    groupInnerCorner: Dp,
): Boolean = xsCorner <= ZeroCornerDp &&
    smallCorner <= ZeroCornerDp &&
    mediumCorner <= ZeroCornerDp &&
    largeCorner <= ZeroCornerDp &&
    groupOuterCorner <= ZeroCornerDp &&
    groupInnerCorner <= ZeroCornerDp

/**
 * 唯一单源形状契约：合并几何圆角刻度（`xsCorner..groupItemSpacing`/`bubbleTailCorner`/`cornerCurve`）、
 * 6 语义角色（`container`/`control`/`pill`/`avatar`/`bubble`/`overlay`）、Material3 硬件快路径形状
 * 与长文切片圆角策略；经由 [fromGeometry] 构造可自动保持 0dp 锐角与硬件 `SkRRect` 快路径不变量。
 */
@Immutable
data class StyleShapeTokens(
    val xsCorner: Dp,
    val smallCorner: Dp,
    val mediumCorner: Dp,
    val largeCorner: Dp,
    val groupOuterCorner: Dp,
    val groupInnerCorner: Dp,
    val groupItemSpacing: Dp,
    val bubbleTailCorner: Dp,
    val cornerCurve: CornerCurve,
    val container: Shape,
    val control: Shape,
    val pill: Shape,
    val avatar: Shape,
    val bubble: Shape,
    val overlay: Shape,
    val materialExtraSmall: CornerBasedShape,
    val materialSmall: CornerBasedShape,
    val materialMedium: CornerBasedShape,
    val materialLarge: CornerBasedShape,
    val materialExtraLarge: CornerBasedShape,
    val sliceShape: (openTop: Boolean, openBottom: Boolean) -> Shape,
    val groupPressedCorner: Dp? = null,
) {
    val isSharpGeometry: Boolean
        get() = isSharpCornerGeometry(
            xsCorner = xsCorner,
            smallCorner = smallCorner,
            mediumCorner = mediumCorner,
            largeCorner = largeCorner,
            groupOuterCorner = groupOuterCorner,
            groupInnerCorner = groupInnerCorner,
        )

    fun shapeFor(radius: Dp): CornerBasedShape =
        cornerShapeFor(cornerCurve, if (isSharpGeometry) ZeroCornerDp else radius)

    fun shapeFor(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): CornerBasedShape =
        if (isSharpGeometry) {
            cornerShapeFor(cornerCurve, ZeroCornerDp)
        } else {
            cornerShapeFor(cornerCurve, topStart, topEnd, bottomEnd, bottomStart)
        }

    /** 映射到 Material 3 Shapes（覆盖全部 8 槽含 M3 1.5.0 `*Increased`/`extraExtraLarge`）：锐角模式全槽归零。 */
    fun toMaterialShapes(): Shapes = Shapes(
        extraSmall = materialExtraSmall,
        small = materialSmall,
        medium = materialMedium,
        large = materialLarge,
        largeIncreased = if (isSharpGeometry) ZeroCornerShape else shapeFor(MaterialLargeIncreasedCorner),
        extraLarge = materialExtraLarge,
        extraLargeIncreased = if (isSharpGeometry) ZeroCornerShape else shapeFor(MaterialExtraLargeIncreasedCorner),
        extraExtraLarge = if (isSharpGeometry) ZeroCornerShape else shapeFor(MaterialExtraExtraLargeCorner),
    )

    /** 气泡切片圆角曲率：优先尊重 `bubble` 槽位显式覆写的超椭圆曲率，否则回退 `cornerCurve`。 */
    fun bubbleSliceCornerCurve(): CornerCurve =
        if (bubble is ContinuousRoundedCornerShape) CornerCurve.Squircle else cornerCurve

    /** `bubble` 槽位是否属于标准圆角或超椭圆曲率族（供聊天切片区分自定义异形/切角覆写）。 */
    fun usesStandardBubbleCurve(): Boolean =
        bubble is RoundedCornerShape || bubble is ContinuousRoundedCornerShape

    fun bubbleSlice(openTop: Boolean = false, openBottom: Boolean = false): Shape =
        sliceShape(openTop, openBottom)

    /**
     * 纯数据计算分组卡片圆角（替代原 `MioControlRenderer.groupedCardShape` 查询钩子）：
     * - 锐角几何（`isSharpGeometry = true`）恒返 [RectangleShape]；
     * - 非成组项返 [control]；
     * - `groupPressedCorner` 非空且处于按压态时收束为按压变形圆角（如 M3E 8.dp），为 null 则无按压变形。
     */
    fun groupedItemShape(
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean = false,
        outerCornerOverride: Dp? = null,
    ): Shape {
        if (isSharpGeometry) return RectangleShape
        if (!grouped) return control
        if (outerCornerOverride == null && container !is CornerBasedShape) return container
        val (top, bottom) = groupedCornerTargets(
            isFirst = isFirst,
            isLast = isLast,
            isPressed = isPressed,
            outerCornerOverride = outerCornerOverride,
        )
        return shapeFor(top, top, bottom, bottom)
    }

    internal fun groupedCornerTargets(
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean,
        outerCornerOverride: Dp? = null,
    ): Pair<Dp, Dp> {
        val outer = outerCornerOverride ?: groupOuterCorner
        val inner = groupInnerCorner
        val pressed = groupPressedCorner
        return if (isPressed && pressed != null) {
            pressed to pressed
        } else {
            (if (isFirst) outer else inner) to (if (isLast) outer else inner)
        }
    }

    companion object {
        /**
         * 权威单源形状工厂：由几何刻度自动派生 6 语义角色、Material3 硬件快路径形状与切片策略。
         * - 当 [isSharpGeometry] 为 true（`xsCorner..groupInnerCorner` 全部 `<= 0.dp`）时，
         *   自动将 6 语义角色与 `sliceShape` 派生为 [RectangleShape]，同时保持 `material*` 为 `RoundedCornerShape(0.dp)`；
         * - 否则按 [cornerCurve] 派生语义角色（`pill`/`avatar` 为 [CircleShape]），
         *   并保持 `material*` 为 [RoundedCornerShape] 以守住硬件 `SkRRect` 快路径；
         * - 支持通过可选参数显式覆写任意语义角色、Material 形状或切片函数。
         */
        fun fromGeometry(
            xsCorner: Dp,
            smallCorner: Dp,
            mediumCorner: Dp,
            largeCorner: Dp,
            groupOuterCorner: Dp,
            groupInnerCorner: Dp,
            groupItemSpacing: Dp,
            bubbleTailCorner: Dp,
            cornerCurve: CornerCurve,
            container: Shape? = null,
            control: Shape? = null,
            pill: Shape? = null,
            avatar: Shape? = null,
            bubble: Shape? = null,
            overlay: Shape? = null,
            materialExtraSmall: CornerBasedShape? = null,
            materialSmall: CornerBasedShape? = null,
            materialMedium: CornerBasedShape? = null,
            materialLarge: CornerBasedShape? = null,
            materialExtraLarge: CornerBasedShape? = null,
            sliceShape: ((openTop: Boolean, openBottom: Boolean) -> Shape)? = null,
            groupPressedCorner: Dp? = null,
        ): StyleShapeTokens {
            val sharp = isSharpCornerGeometry(
                xsCorner = xsCorner,
                smallCorner = smallCorner,
                mediumCorner = mediumCorner,
                largeCorner = largeCorner,
                groupOuterCorner = groupOuterCorner,
                groupInnerCorner = groupInnerCorner,
            )
            val derivedContainer = container ?: if (sharp) RectangleShape else cornerShapeFor(cornerCurve, groupOuterCorner)
            val derivedControl = control ?: if (sharp) RectangleShape else cornerShapeFor(cornerCurve, mediumCorner)
            val derivedPill = pill ?: if (sharp) RectangleShape else CircleShape
            val derivedAvatar = avatar ?: if (sharp) RectangleShape else CircleShape
            val derivedBubble = bubble ?: if (sharp) RectangleShape else cornerShapeFor(cornerCurve, largeCorner)
            val derivedOverlay = overlay ?: if (sharp) RectangleShape else cornerShapeFor(cornerCurve, largeCorner)
            val derivedMaterialXs = materialExtraSmall ?: if (sharp) ZeroCornerShape else RoundedCornerShape(xsCorner)
            val derivedMaterialSm = materialSmall ?: if (sharp) ZeroCornerShape else RoundedCornerShape(smallCorner)
            val derivedMaterialMd = materialMedium ?: if (sharp) ZeroCornerShape else RoundedCornerShape(mediumCorner)
            val derivedMaterialLg = materialLarge ?: if (sharp) ZeroCornerShape else RoundedCornerShape(largeCorner)
            val derivedMaterialXl = materialExtraLarge ?: if (sharp) ZeroCornerShape else RoundedCornerShape(groupOuterCorner)
            val derivedSlice = sliceShape ?: if (sharp && bubble == null) {
                SharpBubbleSliceShape
            } else {
                DefaultBubbleSliceShape(derivedBubble)
            }
            return StyleShapeTokens(
                xsCorner = xsCorner,
                smallCorner = smallCorner,
                mediumCorner = mediumCorner,
                largeCorner = largeCorner,
                groupOuterCorner = groupOuterCorner,
                groupInnerCorner = groupInnerCorner,
                groupItemSpacing = groupItemSpacing,
                bubbleTailCorner = bubbleTailCorner,
                cornerCurve = cornerCurve,
                container = derivedContainer,
                control = derivedControl,
                pill = derivedPill,
                avatar = derivedAvatar,
                bubble = derivedBubble,
                overlay = derivedOverlay,
                materialExtraSmall = derivedMaterialXs,
                materialSmall = derivedMaterialSm,
                materialMedium = derivedMaterialMd,
                materialLarge = derivedMaterialLg,
                materialExtraLarge = derivedMaterialXl,
                sliceShape = derivedSlice,
                groupPressedCorner = groupPressedCorner,
            )
        }
    }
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

/**
 * 1 包 1 字体排版契约：当前 UI 风格包统一决定全应用 UI 与正文主字体及代码等宽字体。
 */
@Immutable
data class StyleTypographyTokens(
    val fontFamily: FontFamily,
    val codeFontFamily: FontFamily,
    val useExpressiveTypography: Boolean,
) {
    /** 映射为 WebView / Mermaid / 沙箱可用的 CSS 主字体族声明。 */
    fun cssFontFamily(): String = when (fontFamily) {
        FontFamily.Monospace -> DefaultMonoCssFontFamily
        FontFamily.Serif -> DefaultSerifCssFontFamily
        else -> DefaultSansCssFontFamily
    }

    /** 映射为 WebView / 沙箱可用的 CSS 等宽代码字体族声明。 */
    fun cssCodeFontFamily(): String = when (codeFontFamily) {
        FontFamily.Serif -> DefaultSerifCssFontFamily
        FontFamily.SansSerif -> DefaultSansCssFontFamily
        else -> DefaultMonoCssFontFamily
    }
}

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
    val paradigm: MotionParadigm,
    val pressFeedback: PressFeedback,
    val colorTransitionMs: Int,
    val navTransitions: StyleNavTransitions,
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
 * OS 自治系统度量底线（11 项全部编译期非空必填、经 `StylePackValidator` 强制硬底线校验）：
 * 业务层与弹窗/底栏统一通过 `MaterialTheme.mioBaselines` 消费，由各风格包自主声明。
 */
@Immutable
data class StyleBaselines(
    val touchTargetMin: Dp,
    val dialogMinWidth: Dp,
    val pageSideInset: Dp,
    val pageBottomInset: Dp,
    val anchorGap: Dp,
    val viewportEdgeGap: Dp,
    val fabClearance: Dp,
    val bottomNavClearance: Dp,
    val segmentTabClearance: Dp,
    val avatarSize: Dp,
    val avatarCompactSize: Dp,
)

/**
 * 开放式 StylePack 完整设计 Token 刻度集合（全部 8 组子刻度编译期非空必填、零静默默认值）。
 */
@Immutable
data class StylePackTokens(
    val shapes: StyleShapeTokens,
    val spacing: MioStyleSpacing,
    val icons: MioStyleIcons,
    val controls: MioStyleControls,
    val borders: MioStyleBorders,
    val baselines: StyleBaselines,
    val typography: StyleTypographyTokens,
    val motion: StyleMotionTokens,
)
