package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.feature.chat.message.parts.respectMessageSurface
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.SharedSurfaceBackdrop
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import com.mine.mio.feature.chat.message.presentation.VisibleSurfaceItem
import com.mine.mio.feature.chat.message.presentation.computeVisibleSurfaceSegments
import kotlin.math.roundToInt

internal class TimelineSurfaceGeometry {
    var root: LayoutCoordinates? = null
    private val bounds = LinkedHashMap<RowKey, Rect>()
    var revision by mutableIntStateOf(0)
        private set
    fun place(key: RowKey, coordinates: LayoutCoordinates) {
        val viewport = root?.takeIf { it.isAttached } ?: return
        if (!coordinates.isAttached) return
        val top = viewport.localPositionOf(coordinates, Offset.Zero)
        val rect = Rect(top, coordinates.size.let { androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) })
        if (bounds[key] != rect) { bounds[key] = rect; revision++ }
    }
    fun remove(key: RowKey) { if (bounds.remove(key) != null) revision++ }
    fun current(): Map<RowKey, Rect> = bounds.toMap()
}

@Composable
internal fun Modifier.timelineSurfaceRow(row: ChatRow, geometry: TimelineSurfaceGeometry): Modifier {
    DisposableEffect(row.key, geometry) { onDispose { geometry.remove(row.key) } }
    return onPlaced { geometry.place(row.key, it) }
}

/** A visible continuous segment has one material host. Rows never restart a gradient,
 * texture or blur independently. Header/action chrome and real gaps stay transparent. */
@Composable
internal fun TimelineSurfaceLayer(
    rows: List<ChatRow>, list: LazyListState, geometry: TimelineSurfaceGeometry, config: MessageDisplayConfig,
    modifier: Modifier = Modifier, content: @Composable () -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val user = engine.surface(SurfaceSlot.UserBubble, config.hazeState).respectMessageSurface()
    val assistant = engine.surface(SurfaceSlot.AssistantBubble, config.hazeState).respectMessageSurface()
    val haze = config.hazeState ?: remember { dev.chrisbanes.haze.HazeState() }
    // The list has no subcomposing ancestor. Geometry only invalidates the independent
    // material sibling; creating material hosts can never force the Lazy subtree to measure.
    Box(modifier.clipToBounds().onPlaced { geometry.root = it }) {
        TimelineSurfaceMaterials(rows, list, geometry, user, assistant, haze)
        Box(Modifier.fillMaxSize()) { content() }
    }
}

/** The independent material carrier may subcompose its own hosts after actual row placement;
 * it never owns the Lazy list, so material composition cannot reenter that list's measure. */
@Composable
private fun TimelineSurfaceMaterials(rows: List<ChatRow>, list: LazyListState, geometry: TimelineSurfaceGeometry,
    user: SurfaceStyle, assistant: SurfaceStyle, haze: dev.chrisbanes.haze.HazeState) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val observed = geometry.revision
        val viewport = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val positions = geometry.current()
        val visibleKeys = list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
        val items = rows.mapNotNull { row ->
            if (row.key.toString() !in visibleKeys) return@mapNotNull null
            val rect = positions[row.key]?.takeIf { it.height > 0 && it.overlaps(viewport) } ?: return@mapNotNull null
            VisibleSurfaceItem(row.decoration, rect.top.roundToInt(), rect.bottom.roundToInt(),
                rect.left.roundToInt(), rect.width.roundToInt())
        }.sortedBy { it.topPx }
        val segments = computeVisibleSurfaceSegments(items, 0, constraints.maxHeight)
        val back = subcompose("hosts") {
            Box {
                SharedSurfaceBackdrop(segments.filter { it.key.surfaceRole == SurfaceRole.USER_BUBBLE }, user, haze)
                SharedSurfaceBackdrop(segments.filter { it.key.surfaceRole != SurfaceRole.USER_BUBBLE }, assistant, haze)
            }
        }.single().measure(constraints)
        layout(constraints.maxWidth, constraints.maxHeight) { back.place(0, 0) }
    }
}
