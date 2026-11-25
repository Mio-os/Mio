package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListState
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

private val SampleRowCornerRadius = 16.dp

// 两候选仅用于 K2 小样本；未接生产聊天，也不宣称颗粒相位已解决。
internal enum class SurfaceSampleMode { SPLIT, SHARED }

internal data class SurfaceSampleFacts(
    val mode: SurfaceSampleMode,
    val viewport: Rect,
    val visibleRows: Map<RowKey, Rect>,
    val segments: List<VisibleSurfaceSegment>,
    val observedSourceBounds: List<Rect>,
    val surfaceBounds: List<Rect>,
    val effectBounds: List<Rect>,
    val attachedRowHosts: Int,
    val attachedSurfaceHosts: Int,
    val attachedEffectHosts: Int,
    val paintedAreaPx2: Long,
) {
    val observedSourceHosts: Int get() = observedSourceBounds.size
    val surfaceHosts: Int get() = surfaceBounds.size
    val effectHosts: Int get() = effectBounds.size
}

private data class SharedHostKey(val group: SurfaceGroupKey, val index: Int)
private data class SurfaceHostRecord(
    val row: ChatRow?, val surface: Boolean, val effect: Boolean, val bounds: Rect? = null,
)

// 唯一几何所有者：存实际回调时的 Rect 快照，绝不保存可变的子 LayoutCoordinates。
private class SurfaceSampleRegistry(private val listState: LazyListState) {
    var root: LayoutCoordinates? = null
    var lastFacts: SurfaceSampleFacts? = null
    var hosts by mutableStateOf<Map<Any, SurfaceHostRecord>>(emptyMap())
        private set

    fun attach(id: Any, row: ChatRow?, surface: Boolean, effect: Boolean) {
        val record = SurfaceHostRecord(row, surface, effect, hosts[id]?.bounds)
        if (hosts[id] != record) hosts = hosts + (id to record)
    }
    fun detach(id: Any) { if (id in hosts) hosts = hosts - id }
    fun placed(id: Any, row: ChatRow?, surface: Boolean, effect: Boolean, coordinates: LayoutCoordinates) {
        val parent = root?.takeIf { it.isAttached } ?: return
        if (!coordinates.isAttached) return
        val next = LinkedHashMap(hosts)
        // Lazy may keep attached prefetch/cache nodes without placing them. Invalidate those old
        // rectangles while receiving a real row placement; the parent consumes only this snapshot.
        val visibleKeys = if (row == null) null else listState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
        if (visibleKeys != null) next.replaceAll { _, record ->
            if (record.row != null && record.row.key.toString() !in visibleKeys) record.copy(bounds = null) else record
        }
        val bounds = if (row != null && row.key.toString() !in requireNotNull(visibleKeys)) null else
            parent.localBoundingBoxOf(coordinates, clipBounds = false)
        next[id] = SurfaceHostRecord(row, surface, effect, bounds)
        if (next != hosts) hosts = next
    }
}

private val LocalSurfaceSample = staticCompositionLocalOf<SurfaceSampleRegistry?> { null }

private data class SurfaceHostElement(
    val registry: SurfaceSampleRegistry, val id: Any, val row: ChatRow?, val surface: Boolean, val effect: Boolean,
) : ModifierNodeElement<SurfaceHostNode>() {
    override fun create() = SurfaceHostNode(registry, id, row, surface, effect)
    override fun update(node: SurfaceHostNode) = node.update(registry, id, row, surface, effect)
    override fun InspectorInfo.inspectableProperties() { name = "surfaceSampleHost" }
}

private class SurfaceHostNode(
    private var registry: SurfaceSampleRegistry,
    private var id: Any,
    private var row: ChatRow?,
    private var surface: Boolean,
    private var effect: Boolean,
) : Modifier.Node(), LayoutAwareModifierNode, GlobalPositionAwareModifierNode {
    override fun onAttach() { registry.attach(id, row, surface, effect) }
    override fun onDetach() { registry.detach(id) }
    override fun onPlaced(coordinates: LayoutCoordinates) { registry.placed(id, row, surface, effect, coordinates) }
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { registry.placed(id, row, surface, effect, coordinates) }
    fun update(nextRegistry: SurfaceSampleRegistry, nextId: Any, nextRow: ChatRow?, nextSurface: Boolean, nextEffect: Boolean) {
        if (isAttached && (nextRegistry !== registry || nextId != id)) registry.detach(id)
        registry = nextRegistry; id = nextId; row = nextRow; surface = nextSurface; effect = nextEffect
        if (isAttached) registry.attach(id, row, surface, effect)
    }
}

/**
 * Root supplies one sibling background hazeSource and a LazyColumn keyed by row.key.toString().
 * observedSourceBounds must be measured by that source in this sample's local coordinates;
 * empty means no external sources were observed, not that HazeState has no internal areas.
 * Facts count attached AND visible/placed surface hosts, never GPU passes.
 */
@Composable
internal fun ChatRowSurfaceSample(
    rows: List<ChatRow>,
    listState: LazyListState,
    mode: SurfaceSampleMode,
    style: SurfaceStyle,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    onFacts: (SurfaceSampleFacts) -> Unit = {},
    observedSourceBounds: List<Rect> = emptyList(),
    content: @Composable () -> Unit,
) {
    val registry = remember(listState) { SurfaceSampleRegistry(listState) }
    val glass = style.fill is SurfaceFill.Glass
    SubcomposeLayout(modifier.clipToBounds().onPlaced { registry.root = it }) { constraints ->
        require(constraints.hasBoundedWidth && constraints.hasBoundedHeight) { "K2 surface sample needs a bounded viewport" }
        val contentPlaceable = subcompose("content") {
            CompositionLocalProvider(LocalSurfaceSample provides registry) { Box { content() } }
        }.single().measure(constraints)
        val width = contentPlaceable.width
        val height = contentPlaceable.height
        // Real placement callbacks publish the only observable geometry input. Global positioning
        // may deliver later than the first placement; this sample does not promise one-frame entry.
        val hostsAtMeasure = registry.hosts
        layout(width, height) {
            // zIndex keeps backplates below content. Prefer newly delivered placement snapshots;
            // otherwise a later real positioning callback schedules another measure automatically.
            contentPlaceable.place(0, 0, zIndex = 1f)
            val viewport = Rect(0f, 0f, width.toFloat(), height.toFloat())
            val byKey = rows.associateBy { it.key }
            val latestHosts = registry.hosts
            val placedHosts = if (latestHosts === hostsAtMeasure) hostsAtMeasure else latestHosts
            val visible = LinkedHashMap<RowKey, Rect>()
            val items = ArrayList<VisibleSurfaceItem>()
            placedHosts.values.filter { it.row?.key in byKey }.sortedBy { it.bounds?.top }.forEach { record ->
                val row = record.row?.let { byKey[it.key] } ?: return@forEach
                val bounds = record.bounds?.takeIf { it.overlaps(viewport) } ?: return@forEach
                visible[row.key] = bounds
                items += VisibleSurfaceItem(row.decoration, bounds.top.roundToInt(), bounds.bottom.roundToInt(), bounds.left.roundToInt(), bounds.width.roundToInt())
            }
            val segments = computeVisibleSurfaceSegments(items, 0, height)
            val sharedKeys = segments.mapIndexed { index, seg -> SharedHostKey(seg.key, index) }
            val backdrop = subcompose("backdrop") {
                if (mode == SurfaceSampleMode.SHARED) SharedSurfaceBackdrop(segments, style, hazeState, observeHost = { index, _ ->
                    SurfaceHostElement(registry, sharedKeys[index], null, surface = true, effect = glass)
                }) else Box(Modifier)
            }.single().measure(Constraints.fixed(width, height))
            backdrop.place(0, 0, zIndex = 0f)
            val keys: List<Any> = if (mode == SurfaceSampleMode.SHARED) sharedKeys else
                visible.keys.filter { byKey.getValue(it).decoration.surfaceRole != SurfaceRole.NONE }
            val surfaceBounds = keys.mapNotNull { key ->
                registry.hosts[key]?.takeIf { it.surface }?.bounds?.intersect(viewport)
            }.filter { it.width > 0 && it.height > 0 }
            val effectBounds = keys.mapNotNull { key ->
                registry.hosts[key]?.takeIf { it.effect }?.bounds?.intersect(viewport)
            }.filter { it.width > 0 && it.height > 0 }
            val area = surfaceBounds.sumOf { (it.width * it.height).toLong() }
            val facts = SurfaceSampleFacts(
                mode, viewport, visible, segments, observedSourceBounds, surfaceBounds, effectBounds,
                registry.hosts.values.count { it.row != null }, registry.hosts.values.count { it.surface },
                registry.hosts.values.count { it.effect }, area,
            )
            if (facts != registry.lastFacts) { registry.lastFacts = facts; onFacts(facts) }
        }
    }
}

@Composable
internal fun SurfaceSampleRow(
    row: ChatRow,
    mode: SurfaceSampleMode,
    style: SurfaceStyle,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val registry = LocalSurfaceSample.current
    val drawSurface = mode == SurfaceSampleMode.SPLIT && row.decoration.surfaceRole != SurfaceRole.NONE
    val dec = row.decoration
    val shape = RoundedCornerShape(
        topStart = if (dec.isFirstInSurface) SampleRowCornerRadius else 0.dp,
        topEnd = if (dec.isFirstInSurface) SampleRowCornerRadius else 0.dp,
        bottomStart = if (dec.isLastInSurface) SampleRowCornerRadius else 0.dp,
        bottomEnd = if (dec.isLastInSurface) SampleRowCornerRadius else 0.dp,
    )
    val fill = if (drawSurface) Modifier.surface(style, shape, hazeState, !dec.isFirstInSurface, !dec.isLastInSurface) else Modifier
    val observe = if (registry == null) Modifier else SurfaceHostElement(registry, row.key, row, drawSurface, drawSurface && style.fill is SurfaceFill.Glass)
    Box(modifier.then(fill).then(observe)) { content() }
}
