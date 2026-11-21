package com.mine.minechat.feature.flow.component

import androidx.compose.ui.geometry.Offset
import com.mine.minechat.core.model.FlowEdge

private const val EdgeStem = 24f
private const val EdgeApproach = 16f
private const val EdgeSideClear = 10f

internal data class FlowEdgeLayout(val edge: FlowEdge, val route: FlowEdgeRoute)

internal data class FlowEdgeRoute(val points: List<Offset>, val label: Offset)

internal fun flowEdgeRoute(
    source: Offset,
    target: Offset,
    sourceWidth: Float = FlowNodeW.value,
    targetWidth: Float = FlowNodeW.value,
    targetHeight: Float = FlowNodeH.value,
): FlowEdgeRoute {
    if (target.y > source.y) {
        // Rounded corners are symmetric around this point, so it stays at half the path length.
        val midpoint = (source + target) / 2f
        val points = if (source.x == target.x) {
            listOf(source, target)
        } else {
            listOf(source, Offset(source.x, midpoint.y), Offset(target.x, midpoint.y), target)
        }
        return FlowEdgeRoute(points, midpoint)
    }

    // Reverse edges take the right corridor outside both cards, including while the ports cross.
    val right = maxOf(source.x + sourceWidth / 2f, target.x + targetWidth / 2f) + EdgeSideClear
    val bottom = maxOf(source.y + EdgeStem, target.y + targetHeight + EdgeSideClear)
    val top = target.y - EdgeApproach
    val points = listOf(
        source, Offset(source.x, bottom), Offset(right, bottom),
        Offset(right, top), Offset(target.x, top), target,
    )
    return FlowEdgeRoute(points, Offset(right, (top + bottom) / 2f))
}

internal fun edgeUnit(a: Offset, b: Offset): Offset {
    val vector = b - a
    val length = vector.getDistance()
    return if (length == 0f) Offset(0f, 1f) else vector / length
}
