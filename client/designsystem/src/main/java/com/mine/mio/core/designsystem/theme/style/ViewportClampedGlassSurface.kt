package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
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
    if (glassFill == null || hazeState == null || viewportBounds == null) {
        Surface(
            shape = shape,
            color = Color.Transparent,
            contentColor = contentColor,
            modifier = modifier.surface(style, shape, hazeState, openTop, openBottom),
        ) {
            val insideGlass = glassFill != null && hazeState != null
            CompositionLocalProvider(LocalInsideGlassSurface provides insideGlass) {
                content()
            }
        }
        return
    }

    val bubbleTopInWindow = remember { mutableFloatStateOf(Float.NaN) }
    val lastSlice = remember { arrayOfNulls<IntRange>(1) }
    val elevation = if (style.elevation > 0.dp) Modifier.shadow(style.elevation, shape) else Modifier
    val stroke = style.stroke?.let {
        if (openTop || openBottom) Modifier.segmentStroke(it, shape, openTop, openBottom)
        else Modifier.border(it.width, it.color, shape)
    } ?: Modifier

    // Direct 2-child Layout instead of Box + matchParentSize(): Box.matchParentSize() constructs
    // Constraints.fixed(width, bubbleHeight), which crashes with IllegalArgumentException once
    // a giant bubble exceeds Compose's 262,143px Constraints ceiling (~35k+ tokens).
    Layout(
        content = {
            Box(Modifier.hazeBlur(HazeInput.Sources(hazeState), glassFill.hazeStyle))
            Box {
                CompositionLocalProvider(
                    LocalContentColor provides contentColor,
                    LocalInsideGlassSurface provides true,
                ) {
                    content()
                }
            }
        },
        modifier = modifier
            .then(elevation)
            .clip(shape)
            .then(stroke)
            .onGloballyPositioned { coords ->
                bubbleTopInWindow.floatValue = coords.positionInWindow().y
            },
    ) { measurables, constraints ->
        val contentPlaceable = measurables[1].measure(constraints)
        val bubbleW = contentPlaceable.width
        val bubbleH = contentPlaceable.height
        if (bubbleW <= 0 || bubbleH <= 0) {
            return@Layout layout(bubbleW.coerceAtLeast(0), bubbleH.coerceAtLeast(0)) {
                contentPlaceable.placeRelative(0, 0)
            }
        }
        val vp = viewportBounds()
        // Short bubbles (<= 1 viewport + 2x overscan) avoid reading bubbleTopInWindow so
        // scrolling ordinary messages never invalidates this Layout pass.
        val slice = if (vp != null && bubbleH > vp.height.toInt() + GlassClampOverscanPx * 2) {
            computeClampedGlassSlice(
                bubbleHeightPx = bubbleH,
                viewportTopPx = vp.top,
                viewportBottomPx = vp.bottom,
                bubbleTopInWindowPx = bubbleTopInWindow.floatValue,
                previous = lastSlice[0],
            )
        } else {
            0..bubbleH.coerceAtMost(SafeMaxBlurConstraintHeightPx)
        }
        if (!isLookingAhead) {
            lastSlice[0] = slice
        }
        val sliceH = (slice.last - slice.first).coerceIn(0, SafeMaxBlurConstraintHeightPx)
        val hazePlaceable = if (sliceH > 0) {
            measurables[0].measure(Constraints.fixed(bubbleW, sliceH))
        } else {
            null
        }
        layout(bubbleW, bubbleH) {
            hazePlaceable?.placeRelative(0, slice.first)
            contentPlaceable.placeRelative(0, 0)
        }
    }
}
