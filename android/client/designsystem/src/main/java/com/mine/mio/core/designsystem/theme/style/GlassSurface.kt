package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.registerOnLayoutRectChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs

// 亚像素连续移动阈值（1px）：配合浮点平移采样彻底消除 4px 跳变，同时静态停驻零无效重绘。
private const val MinimalGlassMoveThresholdPx = 1f
// 防御极长单块（如单段超长代码）触碰 Compose Constraints 262,143px 位域上限。
private const val SafeMaxBackdropHeightPx = 16_384

internal val LocalStaticBackdropDrawObserver = compositionLocalOf<(() -> Unit)?> { null }

/**
 * 全平台统一的极简毛玻璃表面容器（聊天气泡、32dp 头像、紧凑流程胶囊、摘要卡同源）：
 * - 非 Glass 材质或动态视频壁纸：直接落标准单 Box + [Modifier.surface]；
 * - 纯色底 [StaticBackdropMode.PassthroughTint]：单 Box 平涂 tint + 内外影 + 描边，零位置监听；
 * - 静态预模糊壁纸 [StaticBackdropMode.PreBlurredImage]：
 *   - `isolateBackdropLayer = false`（头像 / 胶囊等小控件）：单一 Box 直接绘制浮点亚像素壁纸切片，零多余 RenderNode；
 *   - `isolateBackdropLayer = true`（正文字泡 / 摘要卡）：壁纸绘制隔离在独立 `graphicsLayer` 背景子节点，
 *     120Hz 滚动仅重录 1 条 drawImage 指令，正文 DisplayList 与外层零重录；支持 `openTop`/`openBottom` 零缝拼接。
 */
@Composable
fun GlassSurface(
    style: SurfaceStyle,
    shape: Shape,
    hazeState: HazeState?,
    contentColor: Color = LocalContentColor.current,
    openTop: Boolean = false,
    openBottom: Boolean = false,
    isolateBackdropLayer: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val glassFill = style.fill as? SurfaceFill.Glass
    val staticBackdrop = LocalStaticBlurredBackdrop.current
    if (glassFill == null || staticBackdrop == null || staticBackdrop.mode == StaticBackdropMode.Dynamic) {
        val insideGlass = glassFill != null && hazeState != null
        Box(modifier = modifier.surface(style, shape, hazeState, openTop, openBottom)) {
            CompositionLocalProvider(
                LocalContentColor provides contentColor,
                LocalInsideGlassSurface provides insideGlass,
            ) {
                content()
            }
        }
        return
    }
    if (staticBackdrop.mode == StaticBackdropMode.PassthroughTint) {
        val tintColor = glassFill.tint.copy(alpha = glassFill.tintAlpha)
        Box(
            modifier = modifier
                .applyOuterShadows(style, shape, openTop, openBottom)
                .background(tintColor, shape)
                .applyInnerShadows(style, shape, openTop, openBottom)
                .applyRimStroke(style, shape, openTop, openBottom)
                .let { base -> style.customModifier?.let { fn -> base.fn(shape) } ?: base },
        ) {
            CompositionLocalProvider(
                LocalContentColor provides contentColor,
                LocalInsideGlassSurface provides true,
            ) {
                content()
            }
        }
        return
    }
    val drawObserver = LocalStaticBackdropDrawObserver.current
    if (!isolateBackdropLayer) {
        Box(
            modifier = modifier
                .applyOuterShadows(style, shape, openTop, openBottom)
                .clip(shape)
                .then(
                    MinimalPreBlurredBackdropElement(
                        backdrop = staticBackdrop,
                        tint = glassFill.tint,
                        tintAlpha = glassFill.tintAlpha,
                        drawObserver = drawObserver,
                    ),
                )
                .applyInnerShadows(style, shape, openTop, openBottom)
                .applyRimStroke(style, shape, openTop, openBottom)
                .let { base -> style.customModifier?.let { fn -> base.fn(shape) } ?: base },
        ) {
            CompositionLocalProvider(
                LocalContentColor provides contentColor,
                LocalInsideGlassSurface provides true,
            ) {
                content()
            }
        }
        return
    }
    Layout(
        content = {
            Box(
                Modifier
                    .graphicsLayer()
                    .then(
                        MinimalPreBlurredBackdropElement(
                            backdrop = staticBackdrop,
                            tint = glassFill.tint,
                            tintAlpha = glassFill.tintAlpha,
                            drawObserver = drawObserver,
                        ),
                    ),
            )
            Box(Modifier.applyInnerShadows(style, shape, openTop, openBottom)) {
                CompositionLocalProvider(
                    LocalContentColor provides contentColor,
                    LocalInsideGlassSurface provides true,
                ) {
                    content()
                }
            }
        },
        modifier = modifier
            .applyOuterShadows(style, shape, openTop, openBottom)
            .clip(shape)
            .applyRimStroke(style, shape, openTop, openBottom)
            .let { base -> style.customModifier?.let { fn -> base.fn(shape) } ?: base },
    ) { measurables, constraints ->
        val contentPlaceable = measurables[1].measure(constraints)
        val bubbleW = contentPlaceable.width
        val bubbleH = contentPlaceable.height
        if (bubbleW <= 0 || bubbleH <= 0) {
            return@Layout layout(bubbleW.coerceAtLeast(0), bubbleH.coerceAtLeast(0)) {
                contentPlaceable.placeRelative(0, 0)
            }
        }
        val backdropH = bubbleH.coerceAtMost(SafeMaxBackdropHeightPx)
        val backdropPlaceable = measurables[0].measure(Constraints.fixed(bubbleW, backdropH))
        layout(bubbleW, bubbleH) {
            backdropPlaceable.placeRelative(0, 0)
            contentPlaceable.placeRelativeWithLayer(0, 0)
        }
    }
}

private data class MinimalPreBlurredBackdropElement(
    val backdrop: StaticBlurredBackdropState,
    val tint: Color,
    val tintAlpha: Float,
    val drawObserver: (() -> Unit)?,
) : ModifierNodeElement<MinimalPreBlurredBackdropNode>() {
    override fun create(): MinimalPreBlurredBackdropNode =
        MinimalPreBlurredBackdropNode(backdrop, tint, tintAlpha, drawObserver)

    override fun update(node: MinimalPreBlurredBackdropNode) {
        val changed = node.backdrop !== backdrop ||
            node.tint != tint ||
            node.tintAlpha != tintAlpha ||
            node.drawObserver !== drawObserver
        node.backdrop = backdrop
        node.tint = tint
        node.tintAlpha = tintAlpha
        node.drawObserver = drawObserver
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "minimalPreBlurredBackdrop"
    }
}

private class MinimalPreBlurredBackdropNode(
    var backdrop: StaticBlurredBackdropState,
    var tint: Color,
    var tintAlpha: Float,
    var drawObserver: (() -> Unit)?,
) : Modifier.Node(), DrawModifierNode {
    private var originX: Float = Float.NaN
    private var originY: Float = Float.NaN
    private var rectHandle: DelegatableNode.RegistrationHandle? = null

    override fun onAttach() {
        rectHandle = registerOnLayoutRectChanged(
            throttleMillis = 0L,
            debounceMillis = 0L,
        ) { rect ->
            val px = rect.positionInWindow.x.toFloat()
            val py = rect.positionInWindow.y.toFloat()
            val firstSample = !originX.isFinite() || !originY.isFinite()
            if (firstSample ||
                abs(px - originX) >= MinimalGlassMoveThresholdPx ||
                abs(py - originY) >= MinimalGlassMoveThresholdPx
            ) {
                originX = px
                originY = py
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        rectHandle?.unregister()
        rectHandle = null
        originX = Float.NaN
        originY = Float.NaN
    }

    override fun ContentDrawScope.draw() {
        drawStaticGlassBackdrop(
            backdrop = backdrop,
            tint = tint,
            bubbleOriginX = if (originX.isFinite()) originX else backdrop.originInWindow.x,
            bubbleOriginY = if (originY.isFinite()) originY else backdrop.originInWindow.y,
            viewportBounds = null,
            tintAlpha = tintAlpha,
        )
        drawObserver?.invoke()
        drawContent()
    }
}
