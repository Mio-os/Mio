package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.feature.chat.message.parts.respectMessageSurface
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.SharedSurfaceBackdrop
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import com.mine.mio.feature.chat.message.presentation.SurfaceGroupKey
import com.mine.mio.feature.chat.message.presentation.VisibleSurfaceSegment
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.parts.richtext.LocalBodyFonts
import com.mine.mio.feature.chat.message.presentation.VisibleSurfaceItem
import com.mine.mio.feature.chat.message.presentation.computeVisibleSurfaceSegments
import kotlin.math.roundToInt

internal class TimelineSurfaceGeometry {
    var root: LayoutCoordinates? = null
        private set
    private data class Placement(val revision: Long, val rect: Rect)
    private val bounds = LinkedHashMap<RowKey, Placement>()
    private val horizontal = LinkedHashMap<RowKey, Pair<Float, Float>>()
    private val naturalWidths = LinkedHashMap<RowKey, Int>()
    private var versions = emptyMap<RowKey, Long>()
    private var groups = emptyMap<RowKey, SurfaceGroupKey>()
    private var environment: Any? = null
    private var width: Int? = null
    var revision by mutableIntStateOf(0)
        private set
    private var widthRevision by mutableIntStateOf(0)
    private val groupWidths = derivedStateOf(structuralEqualityPolicy()) {
        val observed = widthRevision
        naturalWidths.entries.mapNotNull { entry -> groups[entry.key]?.let { it to entry.value } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
    }
    fun retain(rows: List<ChatRow>, layoutEnvironment: Any) {
        val next = rows.associate { it.key to it.payloadRevision }
        val nextGroups = rows.associate { it.key to group(it) }
        val invalid = versions.keys.filter { next[it] != versions[it] }
        val widthChanged = invalid.any { it in naturalWidths } || environment != layoutEnvironment || groups != nextGroups
        val changed = invalid.any { it in bounds || it in horizontal } || widthChanged
        invalid.forEach { bounds.remove(it); horizontal.remove(it); naturalWidths.remove(it) }
        if (environment != layoutEnvironment) {
            bounds.clear(); horizontal.clear(); naturalWidths.clear(); environment = layoutEnvironment
        }
        versions = next
        groups = nextGroups
        if (widthChanged) widthRevision++
        if (changed) revision++
    }
    fun attach(coordinates: LayoutCoordinates) {
        if (width != coordinates.size.width) {
            width = coordinates.size.width
            bounds.clear(); horizontal.clear(); naturalWidths.clear(); widthRevision++; revision++
        }
        root = coordinates
    }
    fun place(row: ChatRow, coordinates: LayoutCoordinates) {
        val viewport = root?.takeIf { it.isAttached } ?: return
        if (versions[row.key] != row.payloadRevision) return
        if (!coordinates.isAttached) return
        val top = viewport.localPositionOf(coordinates, Offset.Zero)
        val rect = Rect(top, coordinates.size.let { androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) })
        val fact = Placement(row.payloadRevision, rect)
        if (bounds[row.key] != fact || horizontal[row.key] != (rect.left to rect.right)) {
            bounds[row.key] = fact; horizontal[row.key] = rect.left to rect.right; revision++
        }
        if (row.decoration.surfaceRole != SurfaceRole.USER_BUBBLE) recordNaturalWidth(row, coordinates.size.width)
    }
    fun remove(key: RowKey) { if (bounds.remove(key) != null) revision++ }
    fun current(): Map<RowKey, Rect> = bounds.mapValues { it.value.rect }
    private fun group(row: ChatRow) = row.decoration.let { SurfaceGroupKey(it.surfaceOwnerId, it.surfaceRole, it.continuousSegment) }
    fun recordNaturalWidth(row: ChatRow, value: Int) {
        if (versions[row.key] == row.payloadRevision && naturalWidths[row.key] != value) {
            naturalWidths[row.key] = value; widthRevision++; revision++
        }
    }
    fun widthFor(row: ChatRow): Int {
        return groupWidths.value[group(row)] ?: 0
    }

    // A logical outer surface owns one horizontal extent. Offscreen rows retain
    // only this measured width until their source/layout identity changes.
    fun visibleSegments(rows: List<ChatRow>, visibleItems: List<LazyListItemInfo>, viewport: Rect): List<VisibleSurfaceSegment> {
        val visible = visibleItems.filter { it.size > 0 }.mapTo(HashSet()) { it.key.toString() }
        val members = rows.filter { it.decoration.surfaceRole != SurfaceRole.NONE && it.key.toString() in visible }
        val groups = members.groupBy(::group)
        val ready = groups.filterValues { segment ->
            segment.all { bounds[it.key]?.revision == it.payloadRevision && it.key in naturalWidths } &&
                segment.any { (it.payload as? RowPayload.PlainTextPayload)?.text?.isNotBlank() != false }
        }.keys
        val extents = rows.filter { group(it) in ready }.groupBy(::group).mapValues { (_, segment) ->
            val measured = segment.mapNotNull { horizontal[it.key] }
            val width = segment.mapNotNull { naturalWidths[it.key] }.max()
            if (segment.first().decoration.surfaceRole == SurfaceRole.USER_BUBBLE) {
                val right = measured.maxOf { it.second }.roundToInt()
                right - width to right
            } else {
                val left = measured.minOf { it.first }.roundToInt()
                left to left + width
            }
        }
        val items = members.mapNotNull { row ->
            val key = group(row)
            if (key !in ready) return@mapNotNull null
            val rect = bounds[row.key]?.rect?.takeIf { it.height > 0 && it.overlaps(viewport) } ?: return@mapNotNull null
            val extent = extents.getValue(key)
            VisibleSurfaceItem(row.decoration, rect.top.roundToInt(), rect.bottom.roundToInt(), extent.first, extent.second - extent.first)
        }
        return computeVisibleSurfaceSegments(items, viewport.top.roundToInt(), viewport.bottom.roundToInt())
    }
}

@Composable
internal fun Modifier.timelineSurfaceRow(row: ChatRow, geometry: TimelineSurfaceGeometry): Modifier {
    DisposableEffect(row.key, geometry) { onDispose { geometry.remove(row.key) } }
    return onPlaced { geometry.place(row, it) }
}

/** A visible continuous segment has one material host. Rows never restart a gradient,
 * texture or blur independently. Header/action chrome and real gaps stay transparent. */
@Composable
internal fun TimelineSurfaceLayer(
    rows: List<ChatRow>, list: LazyListState, geometry: TimelineSurfaceGeometry, config: MessageDisplayConfig,
    modifier: Modifier = Modifier, observeHost: (VisibleSurfaceSegment) -> Modifier = { Modifier }, content: @Composable () -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val user = engine.surface(SurfaceSlot.UserBubble, config.hazeState).respectMessageSurface()
    val assistant = engine.surface(SurfaceSlot.AssistantBubble, config.hazeState).respectMessageSurface()
    val haze = config.hazeState ?: remember { dev.chrisbanes.haze.HazeState() }
    val density = LocalDensity.current
    val environment = listOf(density.density, density.fontScale, LocalLayoutDirection.current,
        MaterialTheme.typography, LocalTextStyle.current, LocalBodyFonts.current)
    SideEffect { geometry.retain(rows, environment) }
    // The list has no subcomposing ancestor. Geometry only invalidates the independent
    // material sibling; creating material hosts can never force the Lazy subtree to measure.
    Box(modifier.clipToBounds().onPlaced { geometry.attach(it) }) {
        TimelineSurfaceMaterials(rows, list, geometry, user, assistant, haze, observeHost)
        CompositionLocalProvider(LocalTimelineSurfaceGeometry provides geometry) {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }
}

/** The independent material carrier may subcompose its own hosts after actual row placement;
 * it never owns the Lazy list, so material composition cannot reenter that list's measure. */
@Composable
private fun TimelineSurfaceMaterials(rows: List<ChatRow>, list: LazyListState, geometry: TimelineSurfaceGeometry,
    user: SurfaceStyle, assistant: SurfaceStyle, haze: dev.chrisbanes.haze.HazeState,
    observeHost: (VisibleSurfaceSegment) -> Modifier) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val observed = geometry.revision
        val viewport = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val segments = geometry.visibleSegments(rows, list.layoutInfo.visibleItemsInfo, viewport)
        val back = subcompose("hosts") {
            Box {
                SharedSurfaceBackdrop(segments.filter { it.key.surfaceRole == SurfaceRole.USER_BUBBLE }, user, haze,
                    observeHost = { _, segment -> observeHost(segment) })
                SharedSurfaceBackdrop(segments.filter { it.key.surfaceRole != SurfaceRole.USER_BUBBLE }, assistant, haze,
                    observeHost = { _, segment -> observeHost(segment) })
            }
        }.single().measure(constraints)
        layout(constraints.maxWidth, constraints.maxHeight) { back.place(0, 0) }
    }
}
