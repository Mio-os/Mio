package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val SharedBackdropCornerRadius = 16.dp

// K2 候选：只合并实际相接、同宽的可见表面；此模型不证明纹理相位或 GPU 性能。
@Immutable
internal data class SurfaceGroupKey(val surfaceOwnerId: String, val surfaceRole: SurfaceRole, val continuousSegment: Int)

@Immutable
internal data class VisibleSurfaceItem(
    val decoration: GroupDecoration,
    val topPx: Int,
    val bottomPx: Int,
    val leftPx: Int,
    val widthPx: Int,
)

@Immutable
internal data class VisibleSurfaceSegment(
    val key: SurfaceGroupKey,
    val leftPx: Int,
    val topPx: Int,
    val widthPx: Int,
    val heightPx: Int,
    val openTop: Boolean,
    val openBottom: Boolean,
)

internal fun computeVisibleSurfaceSegments(
    items: List<VisibleSurfaceItem>,
    viewportTopPx: Int,
    viewportBottomPx: Int,
): List<VisibleSurfaceSegment> {
    if (items.isEmpty() || viewportBottomPx <= viewportTopPx) return emptyList()
    val result = ArrayList<VisibleSurfaceSegment>()
    var group: SurfaceGroupKey? = null
    var left = 0
    var width = 0
    var top = 0
    var bottom = 0
    var hasTop = false
    var hasBottom = false
    fun flush() {
        val k = group ?: return
        val t = top.coerceIn(viewportTopPx, viewportBottomPx)
        val b = bottom.coerceIn(t, viewportBottomPx)
        if (b > t && width > 0) result += VisibleSurfaceSegment(
            k, left, t, width, b - t,
            openTop = !hasTop || top < viewportTopPx,
            openBottom = !hasBottom || bottom > viewportBottomPx,
        )
        group = null
    }
    for (item in items.sortedBy { it.topPx }) {
        val dec = item.decoration
        if (dec.surfaceRole == SurfaceRole.NONE || item.widthPx <= 0 || item.bottomPx <= item.topPx) {
            flush()
            continue
        }
        val k = SurfaceGroupKey(dec.surfaceOwnerId, dec.surfaceRole, dec.continuousSegment)
        val touches = item.topPx <= bottom && item.bottomPx >= top
        if (k != group || item.leftPx != left || item.widthPx != width || !touches) {
            flush()
            group = k
            left = item.leftPx
            width = item.widthPx
            top = item.topPx
            bottom = item.bottomPx
            hasTop = dec.isFirstInSurface
            hasBottom = dec.isLastInSurface
        } else {
            top = minOf(top, item.topPx)
            bottom = maxOf(bottom, item.bottomPx)
            hasTop = hasTop || dec.isFirstInSurface
            hasBottom = hasBottom || dec.isLastInSurface
        }
    }
    flush()
    return result
}

// 输入已经是底板本地物理坐标；不把 Lazy viewport offset 当作 Box offset。
@Composable
internal fun SharedSurfaceBackdrop(
    segments: List<VisibleSurfaceSegment>,
    style: SurfaceStyle,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    observeHost: (Int, VisibleSurfaceSegment) -> Modifier = { _, _ -> Modifier },
) {
    Layout(modifier = modifier.fillMaxSize().clipToBounds(), content = {
        segments.forEachIndexed { index, seg ->
            key(seg.key, index) {
                val shape = RoundedCornerShape(
                    topStart = if (seg.openTop) 0.dp else SharedBackdropCornerRadius,
                    topEnd = if (seg.openTop) 0.dp else SharedBackdropCornerRadius,
                    bottomStart = if (seg.openBottom) 0.dp else SharedBackdropCornerRadius,
                    bottomEnd = if (seg.openBottom) 0.dp else SharedBackdropCornerRadius,
                )
                Box(Modifier.surface(style, shape, hazeState, seg.openTop, seg.openBottom)
                    .then(observeHost(index, seg)))
            }
        }
    }) { children, constraints ->
        val placeables = children.mapIndexed { index, child ->
            val seg = segments[index]
            child.measure(Constraints.fixed(seg.widthPx, seg.heightPx))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { index, child ->
                val seg = segments[index]
                // Physical placement owns the origin even when a segment exceeds the viewport.
                child.place(seg.leftPx, seg.topPx)
            }
        }
    }
}
