package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.designsystem.theme.GlassTintAlpha
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.ceil
import kotlin.math.floor

internal const val GlassClampOverscanPx = 256
internal const val GlassClampBucketPx = 128
internal const val GlassClampHysteresisMarginPx = 64
// Compose 64-bit Constraints bit-packing hard ceiling is (1 << 18) - 1 = 262,143px when width > 0.
// Never pass an unclamped giant bubble height into Constraints.fixed(...).
private const val SafeMaxBlurConstraintHeightPx = 16_384

/**
 * Pure slice calculator for clamping a tall Glass backdrop strictly to the visible viewport
 * plus vertical overscan, quantized to [bucketPx] with hysteresis so rapid 120fps flings
 * neither expose an unblurred edge nor reallocate the blur layer every frame.
 *
 * Returns a half-open vertical pixel range `[first, last]` inside `[0, bubbleHeightPx]`.
 * When completely off-screen beyond overscan, returns `0..0` (height 0).
 */
fun computeClampedGlassSlice(
    bubbleHeightPx: Int,
    viewportTopPx: Float,
    viewportBottomPx: Float,
    bubbleTopInWindowPx: Float,
    overscanPx: Int = GlassClampOverscanPx,
    bucketPx: Int = GlassClampBucketPx,
    hysteresisMarginPx: Int = GlassClampHysteresisMarginPx,
    previous: IntRange? = null,
): IntRange {
    if (bubbleHeightPx <= 0) return 0..0
    val viewportHeight = viewportBottomPx - viewportTopPx
    if (!viewportHeight.isFinite() || viewportHeight <= 0f || !bubbleTopInWindowPx.isFinite()) {
        return 0..bubbleHeightPx
    }
    if (bubbleHeightPx <= viewportHeight.toInt() + overscanPx * 2) {
        return 0..bubbleHeightPx
    }
    val localTop = viewportTopPx - bubbleTopInWindowPx
    val localBottom = viewportBottomPx - bubbleTopInWindowPx
    val visTop = floor(localTop).toInt().coerceIn(0, bubbleHeightPx)
    val visBottom = ceil(localBottom).toInt().coerceIn(0, bubbleHeightPx)

    // Completely outside viewport + overscan band: skip allocating a blur layer.
    if (localBottom + overscanPx <= 0f || localTop - overscanPx >= bubbleHeightPx.toFloat()) {
        return 0..0
    }

    if (previous != null && previous.first >= 0 && previous.last <= bubbleHeightPx && previous.last > previous.first) {
        val coversTop = previous.first == 0 || previous.first <= visTop - hysteresisMarginPx
        val coversBottom = previous.last == bubbleHeightPx || previous.last >= visBottom + hysteresisMarginPx
        if (coversTop && coversBottom) {
            return previous
        }
    }

    val safeBucket = bucketPx.coerceAtLeast(1)
    val rawStart = (floor(localTop).toInt() - overscanPx).coerceAtLeast(0)
    val start = (rawStart / safeBucket) * safeBucket
    val rawEnd = (ceil(localBottom).toInt() + overscanPx).coerceAtMost(bubbleHeightPx)
    val end = (((rawEnd + safeBucket - 1) / safeBucket) * safeBucket).coerceIn(start, bubbleHeightPx)
    return start..end
}

/**
 * Assistant bubble surface that keeps ONE continuous rounded shape + hairline border while
 * clamping the inner Haze Gaussian blur layer to the visible viewport band on tall bubbles.
 *
 * Non-glass surfaces, missing [hazeState], or missing [viewportBounds] fall back identically
 * to standard [Surface] + [Modifier.surface].
 */
@Composable
fun ViewportClampedGlassSurface(
    style: SurfaceStyle,
    shape: Shape,
    hazeState: HazeState?,
    contentColor: Color = LocalContentColor.current,
    viewportBounds: (() -> Rect?)? = null,
    openTop: Boolean = false,
    openBottom: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val glassFill = style.fill as? SurfaceFill.Glass
    val staticBackdrop = LocalStaticBlurredBackdrop.current
    if (glassFill != null && staticBackdrop != null && staticBackdrop.mode != StaticBackdropMode.Dynamic) {
        StaticPreBlurredGlassSurface(
            style = style,
            glassFill = glassFill,
            backdrop = staticBackdrop,
            shape = shape,
            contentColor = contentColor,
            viewportBounds = viewportBounds,
            openTop = openTop,
            openBottom = openBottom,
            modifier = modifier,
            content = content,
        )
        return
    }
    if (glassFill == null || hazeState == null || viewportBounds == null) {
        val insideGlass = glassFill != null && hazeState != null
        val opticalProfile = style.opticalProfile()
        if (opticalProfile.benefitsFromIsolatedContentLayer) {
            // 声明式双 RenderNode 分离（对所有内置与自定义多层阴影/斜面/颗粒静态表面自动生效，零风格特判）：
            // 外层 Layout 的 RenderNode 缓存 4 通道静态外壳指令，前景正文经 placeRelativeWithLayer 落入独立子层，
            // 使滚屏视口裁剪（SettledProse / CodeBlock / Table invalidateDraw）绝不触发外层软阴影与斜面描边重录，
            // 同时不调用 Constraints.fixed(w, h)，安全兼容 >262,143px 的超长气泡。
            Layout(
                content = {
                    CompositionLocalProvider(
                        LocalContentColor provides contentColor,
                        LocalInsideGlassSurface provides insideGlass,
                    ) {
                        content()
                    }
                },
                modifier = modifier.surface(style, shape, hazeState, openTop, openBottom),
            ) { measurables, constraints ->
                val contentPlaceable = measurables[0].measure(constraints)
                layout(contentPlaceable.width, contentPlaceable.height) {
                    contentPlaceable.placeRelativeWithLayer(0, 0)
                }
            }
            return
        }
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

    val sliceState = remember { GlassSliceState() }
    val committedSlice = remember { androidx.compose.runtime.mutableStateOf<IntRange?>(null) }

    // Direct 2-child Layout instead of Box + matchParentSize(): Box.matchParentSize() constructs
    // Constraints.fixed(width, bubbleHeight), which crashes with IllegalArgumentException once
    // a giant bubble exceeds Compose's 262,143px Constraints ceiling (~35k+ tokens).
    Layout(
        content = {
            Box(Modifier.hazeBlur(HazeInput.Sources(hazeState), glassFill.hazeStyle))
            // SimpleInnerShadowNode 在 drawContent() 之前绘制内阴影，必须挂在前景内容层上才能位于模糊层之上、正文之下
            Box(Modifier.applyInnerShadows(style, shape)) {
                CompositionLocalProvider(
                    LocalContentColor provides contentColor,
                    LocalInsideGlassSurface provides true,
                ) {
                    content()
                }
            }
        },
        modifier = modifier
            .applyOuterShadows(style, shape)
            .clip(shape)
            .applyRimStroke(style, shape, openTop, openBottom)
            .onGloballyPositioned { coords ->
                val topY = coords.positionInWindow().y
                if (topY == sliceState.topInWindow) return@onGloballyPositioned
                sliceState.topInWindow = topY
                val bubbleH = sliceState.bubbleH
                val vp = viewportBounds()
                if (vp != null && bubbleH > vp.height.toInt() + GlassClampOverscanPx * 2) {
                    val next = computeClampedGlassSlice(
                        bubbleHeightPx = bubbleH,
                        viewportTopPx = vp.top,
                        viewportBottomPx = vp.bottom,
                        bubbleTopInWindowPx = topY,
                        previous = sliceState.slice,
                    )
                    // 仅在 128px 分桶 + 64px 迟滞切片真正换档时才触发重测，
                    // 消除普通逐像素滑动期间每帧强行重测整气泡 + 重录 Draw（4–11ms）的根因。
                    if (next != sliceState.slice) {
                        sliceState.slice = next
                        committedSlice.value = next
                    }
                }
            },
    ) { measurables, constraints ->
        val contentPlaceable = measurables[1].measure(constraints)
        val bubbleW = contentPlaceable.width
        val bubbleH = contentPlaceable.height
        if (bubbleW <= 0 || bubbleH <= 0) {
            sliceState.bubbleH = 0
            return@Layout layout(bubbleW.coerceAtLeast(0), bubbleH.coerceAtLeast(0)) {
                contentPlaceable.placeRelative(0, 0)
            }
        }
        val vp = viewportBounds()
        val stateSlice = committedSlice.value
        val slice = if (vp != null && bubbleH > vp.height.toInt() + GlassClampOverscanPx * 2) {
            if (stateSlice != null && bubbleH == sliceState.bubbleH && stateSlice.last <= bubbleH) {
                stateSlice
            } else {
                computeClampedGlassSlice(
                    bubbleHeightPx = bubbleH,
                    viewportTopPx = vp.top,
                    viewportBottomPx = vp.bottom,
                    bubbleTopInWindowPx = sliceState.topInWindow,
                    previous = sliceState.slice,
                )
            }
        } else {
            0..bubbleH.coerceAtMost(SafeMaxBlurConstraintHeightPx)
        }
        if (!isLookingAhead) {
            sliceState.bubbleH = bubbleH
            sliceState.slice = slice
        }
        val sliceH = (slice.last - slice.first).coerceIn(0, SafeMaxBlurConstraintHeightPx)
        val hazePlaceable = if (sliceH > 0) {
            measurables[0].measure(Constraints.fixed(bubbleW, sliceH))
        } else {
            null
        }
        layout(bubbleW, bubbleH) {
            hazePlaceable?.placeRelative(0, slice.first)
            // 内容层落独立 DisplayList RenderNode（零离屏位图），背景模糊切片换档重排时不触发整气泡万像素正文重录。
            contentPlaceable.placeRelativeWithLayer(0, 0)
        }
    }
}

private class GlassSliceState {
    var topInWindow: Float = Float.NaN
    var bubbleH: Int = 0
    var slice: IntRange? = null
}

internal val LocalStaticBackdropDrawObserver = compositionLocalOf<(() -> Unit)?> { null }

// 静态预模糊玻璃壳（零每帧 Haze 多遍模糊、零 192px 切片重测、零 Constraints 262k 上限）：
// - PassthroughTint：单层扁平圆角容器（标准 background + border + shadow），零自定义 Layout/重复 clip/placeRelativeWithLayer；
// - PreBlurredImage：外层仅持静态 shadow/clip/stroke（零 onGloballyPositioned→MutableFloatState 失效循环），
//   滚屏壁纸切片绘制隔离在独立 graphicsLayer 背景子节点中；超 16,384px 巨型气泡自动将背景子层平移至可见切片，
//   保证全部绘制指令严格落在该子层自身边界内（兼容 API 26–28 ViewLayer 与 captureToImage）。
@Composable
private fun StaticPreBlurredGlassSurface(
    style: SurfaceStyle,
    glassFill: SurfaceFill.Glass,
    backdrop: StaticBlurredBackdropState,
    shape: Shape,
    contentColor: Color,
    viewportBounds: (() -> Rect?)?,
    openTop: Boolean,
    openBottom: Boolean,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (backdrop.mode == StaticBackdropMode.PassthroughTint) {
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
    val bubbleState = remember { PreBlurredBubbleState() }
    val giantSliceState = remember { mutableStateOf<IntRange?>(null) }
    val drawObserver = LocalStaticBackdropDrawObserver.current
    Layout(
        content = {
            Box(
                Modifier
                    .graphicsLayer()
                    .then(
                        PreBlurredBackdropDrawElement(
                            backdrop = backdrop,
                            tint = glassFill.tint,
                            tintAlpha = glassFill.tintAlpha,
                            viewportBounds = viewportBounds,
                            bubbleState = bubbleState,
                            giantSliceState = giantSliceState,
                            drawObserver = drawObserver,
                        ),
                    ),
            )
            // 内阴影置于前景内容层（背景模糊切片之上、正文之下），避免被 PreBlurredBackdropDrawElement 遮盖
            Box(Modifier.applyInnerShadows(style, shape)) {
                CompositionLocalProvider(
                    LocalContentColor provides contentColor,
                    LocalInsideGlassSurface provides true,
                ) {
                    content()
                }
            }
        },
        modifier = modifier
            .applyOuterShadows(style, shape)
            .clip(shape)
            .applyRimStroke(style, shape, openTop, openBottom),
    ) { measurables, constraints ->
        val contentPlaceable = measurables[1].measure(constraints)
        val bubbleW = contentPlaceable.width
        val bubbleH = contentPlaceable.height
        if (bubbleW <= 0 || bubbleH <= 0) {
            if (!isLookingAhead) bubbleState.update(0, 0..0)
            return@Layout layout(bubbleW.coerceAtLeast(0), bubbleH.coerceAtLeast(0)) {
                contentPlaceable.placeRelative(0, 0)
            }
        }
        val slice = if (bubbleH <= SafeMaxBlurConstraintHeightPx) {
            0..bubbleH
        } else {
            val committed = giantSliceState.value
            if (committed != null && bubbleH == bubbleState.bubbleHeightPx && committed.last <= bubbleH) {
                committed
            } else {
                val vp = viewportBounds?.invoke()
                val vpTop = vp?.top ?: backdrop.originInWindow.y
                val vpBottom = vp?.bottom ?: (backdrop.originInWindow.y + backdrop.sizePx.height)
                if (vpBottom > vpTop && bubbleState.bubbleTopInWindow.isFinite()) {
                    computeClampedGlassSlice(
                        bubbleHeightPx = bubbleH,
                        viewportTopPx = vpTop,
                        viewportBottomPx = vpBottom,
                        bubbleTopInWindowPx = bubbleState.bubbleTopInWindow,
                        previous = bubbleState.slice,
                    )
                } else {
                    0..SafeMaxBlurConstraintHeightPx
                }
            }
        }
        val sliceH = (slice.last - slice.first).coerceIn(0, SafeMaxBlurConstraintHeightPx)
        val clampedSlice = slice.first..(slice.first + sliceH)
        if (!isLookingAhead) {
            bubbleState.update(bubbleH, clampedSlice)
        }
        // Always keep the backdrop child placed (even at 0x0 when off-screen) so Compose keeps
        // dispatching onGloballyPositioned to PreBlurredBackdropDrawNode and restores on re-entry.
        val backdropPlaceable = measurables[0].measure(
            Constraints.fixed(if (sliceH > 0) bubbleW else 0, sliceH),
        )
        layout(bubbleW, bubbleH) {
            backdropPlaceable.placeRelative(0, clampedSlice.first)
            contentPlaceable.placeRelativeWithLayer(0, 0)
        }
    }
}

private class PreBlurredBubbleState {
    var bubbleHeightPx: Int = 0
    var slice: IntRange = 0..0
    var bubbleTopInWindow: Float = Float.NaN
    var drawNode: PreBlurredBackdropDrawNode? = null

    fun update(heightPx: Int, nextSlice: IntRange) {
        val changed = bubbleHeightPx != heightPx || slice != nextSlice
        bubbleHeightPx = heightPx
        slice = nextSlice
        if (changed) drawNode?.invalidateDraw()
    }
}

private data class PreBlurredBackdropDrawElement(
    val backdrop: StaticBlurredBackdropState,
    val tint: Color,
    val tintAlpha: Float,
    val viewportBounds: (() -> Rect?)?,
    val bubbleState: PreBlurredBubbleState,
    val giantSliceState: MutableState<IntRange?>,
    val drawObserver: (() -> Unit)?,
) : ModifierNodeElement<PreBlurredBackdropDrawNode>() {
    override fun create(): PreBlurredBackdropDrawNode =
        PreBlurredBackdropDrawNode(backdrop, tint, tintAlpha, viewportBounds, bubbleState, giantSliceState, drawObserver)

    override fun update(node: PreBlurredBackdropDrawNode) {
        val changed = node.backdrop !== backdrop ||
            node.tint != tint ||
            node.tintAlpha != tintAlpha ||
            node.viewportBounds !== viewportBounds ||
            node.bubbleState !== bubbleState ||
            node.giantSliceState !== giantSliceState ||
            node.drawObserver !== drawObserver
        if (node.bubbleState !== bubbleState) {
            if (node.bubbleState.drawNode === node) node.bubbleState.drawNode = null
            node.bubbleState = bubbleState
            bubbleState.drawNode = node
        }
        node.backdrop = backdrop
        node.tint = tint
        node.tintAlpha = tintAlpha
        node.viewportBounds = viewportBounds
        node.giantSliceState = giantSliceState
        node.drawObserver = drawObserver
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "preBlurredBackdropDraw"
    }
}

private class PreBlurredBackdropDrawNode(
    var backdrop: StaticBlurredBackdropState,
    var tint: Color,
    var tintAlpha: Float,
    var viewportBounds: (() -> Rect?)?,
    var bubbleState: PreBlurredBubbleState,
    var giantSliceState: MutableState<IntRange?>,
    var drawObserver: (() -> Unit)?,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    private var originX: Float = 0f
    private var originY: Float = 0f

    override fun onAttach() {
        bubbleState.drawNode = this
    }

    override fun onDetach() {
        if (bubbleState.drawNode === this) bubbleState.drawNode = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val p = coordinates.positionInWindow()
        val bubbleTopY = p.y - bubbleState.slice.first
        bubbleState.bubbleTopInWindow = bubbleTopY
        if (bubbleState.bubbleHeightPx > SafeMaxBlurConstraintHeightPx) {
            val vp = viewportBounds?.invoke()
            val vpTop = vp?.top ?: backdrop.originInWindow.y
            val vpBottom = vp?.bottom ?: (backdrop.originInWindow.y + backdrop.sizePx.height)
            if (vpBottom > vpTop) {
                val next = computeClampedGlassSlice(
                    bubbleHeightPx = bubbleState.bubbleHeightPx,
                    viewportTopPx = vpTop,
                    viewportBottomPx = vpBottom,
                    bubbleTopInWindowPx = bubbleTopY,
                    previous = bubbleState.slice,
                )
                if (next != bubbleState.slice && next != giantSliceState.value) {
                    giantSliceState.value = next
                }
            }
        }
        if (p.x != originX || p.y != originY) {
            originX = p.x
            originY = p.y
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawStaticGlassBackdrop(
            backdrop = backdrop,
            tint = tint,
            bubbleOriginX = originX,
            bubbleOriginY = originY,
            viewportBounds = viewportBounds?.invoke(),
            tintAlpha = tintAlpha,
        )
        drawObserver?.invoke()
        drawContent()
    }
}
