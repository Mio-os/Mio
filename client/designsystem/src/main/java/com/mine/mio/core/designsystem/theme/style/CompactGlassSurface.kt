package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.registerOnLayoutRectChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs

/**
 * Lightweight glass surface strictly for small bounded UI chrome inside scrolling lists
 * (32dp avatars, compact 32dp process pills) that never expand to multi-screen height.
 *
 * - Non-glass / Dynamic backdrop: delegates directly to [Modifier.surface].
 * - [StaticBackdropMode.PassthroughTint]: flat rounded tint background, zero layout/draw callbacks.
 * - [StaticBackdropMode.PreBlurredImage]: isolates backdrop drawing inside its own [graphicsLayer]
 *   sibling behind the foreground content so texel-quantized (4px) `invalidateDraw()` never
 *   invalidates or re-records inner shadows, rim stroke, text, or icons; uses `throttleMillis = 0`
 *   so 120Hz scrolling stays frame-locked without 60Hz backdrop judder or dropped resting offsets.
 */
@Composable
fun CompactGlassSurface(
    style: SurfaceStyle,
    shape: Shape,
    hazeState: HazeState?,
    contentColor: Color = LocalContentColor.current,
    openTop: Boolean = false,
    openBottom: Boolean = false,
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
                .applyOuterShadows(style, shape)
                .background(tintColor, shape)
                .applyInnerShadows(style, shape)
                .applyRimStroke(style, shape, openTop, openBottom),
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
    Box(
        modifier = modifier
            .applyOuterShadows(style, shape)
            .clip(shape)
            .applyRimStroke(style, shape, openTop, openBottom),
        propagateMinConstraints = true,
    ) {
        // 独立 RenderNode 隔离背景采样：滚屏每移动 4px 仅重录单次 drawImage+drawRect，绝不牵连前景与描边重录。
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .then(
                    CompactPreBlurredBackdropElement(
                        backdrop = staticBackdrop,
                        tint = glassFill.tint,
                        tintAlpha = glassFill.tintAlpha,
                    ),
                ),
        )
        Box(modifier = Modifier.applyInnerShadows(style, shape)) {
            CompositionLocalProvider(
                LocalContentColor provides contentColor,
                LocalInsideGlassSurface provides true,
            ) {
                content()
            }
        }
    }
}

private data class CompactPreBlurredBackdropElement(
    val backdrop: StaticBlurredBackdropState,
    val tint: Color,
    val tintAlpha: Float,
) : ModifierNodeElement<CompactPreBlurredBackdropNode>() {
    override fun create(): CompactPreBlurredBackdropNode =
        CompactPreBlurredBackdropNode(backdrop, tint, tintAlpha)

    override fun update(node: CompactPreBlurredBackdropNode) {
        val changed = node.backdrop !== backdrop ||
            node.tint != tint ||
            node.tintAlpha != tintAlpha
        node.backdrop = backdrop
        node.tint = tint
        node.tintAlpha = tintAlpha
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "compactPreBlurredBackdrop"
    }
}

private class CompactPreBlurredBackdropNode(
    var backdrop: StaticBlurredBackdropState,
    var tint: Color,
    var tintAlpha: Float,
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
                abs(px - originX) >= StaticBlurDownscale ||
                abs(py - originY) >= StaticBlurDownscale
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
        drawContent()
    }
}
