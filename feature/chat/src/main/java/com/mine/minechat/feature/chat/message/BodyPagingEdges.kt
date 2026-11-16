package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import kotlin.math.abs

internal class BodyPageEdge(val earlier: Boolean, val load: () -> Unit) {
    var coordinates: LayoutCoordinates? = null
}

internal val LocalBodyPaging = staticCompositionLocalOf<BodyPagingEdges?> { null }

internal class BodyPagingEdges(private val positions: BodyReadPositions) {
    private val edges = mutableSetOf<BodyPageEdge>()

    fun add(edge: BodyPageEdge) { edges.add(edge) }
    fun remove(edge: BodyPageEdge) { edges.remove(edge) }

    fun nearest(earlier: Boolean): BodyPageEdge? {
        val root = positions.viewport?.takeIf { it.isAttached } ?: return null
        val height = root.size.height
        if (height == 0) return null
        var nearest: BodyPageEdge? = null
        var nearDistance = Float.MAX_VALUE
        for (edge in edges) {
            if (edge.earlier != earlier) continue
            val coordinates = edge.coordinates?.takeIf { it.isAttached } ?: continue
            val top = root.localPositionOf(coordinates, Offset.Zero).y
            val bottom = top + coordinates.size.height
            val distance = if (earlier) abs(bottom) else abs(top - height)
            val inBand = if (earlier) top <= height && bottom >= -height / 2f else bottom >= 0f && top <= height * 1.5f
            if (inBand && distance < nearDistance) {
                nearDistance = distance
                nearest = edge
            }
        }
        return nearest
    }
}
