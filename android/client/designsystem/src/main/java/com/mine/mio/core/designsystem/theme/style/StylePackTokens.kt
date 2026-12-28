package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono

private val DefaultShapeSmallCorner = 8.dp
private val DefaultShapeLargeCorner = 16.dp
internal const val DefaultColorTransitionMs = 360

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

enum class PressFeedback { Scale, FlipInset, HardOffset, InvertFlash, None }

@Immutable
data class StyleMotionTokens(
    val paradigm: MotionParadigm = MotionParadigm.Smooth,
    val pressFeedback: PressFeedback = PressFeedback.Scale,
    val colorTransitionMs: Int = DefaultColorTransitionMs,
) {
    init {
        require(colorTransitionMs >= 0) { "colorTransitionMs must be >= 0 (was $colorTransitionMs)" }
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
