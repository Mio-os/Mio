package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val LocalStreamTailPlacement = compositionLocalOf<StreamTailPlacement?> { null }
internal val LocalStreamTailKey = compositionLocalOf<String?> { null }
internal val LocalStreamBlockEntry = compositionLocalOf<StreamEntryScope?> { null }

internal data class StreamEntryScope(
    val placement: StreamTailPlacement,
    val rowKey: String,
    val foreground: State<Any?>,
    val epoch: Any,
) {
    val isCurrent: Boolean get() = foreground.value === epoch
}

// A reattached row takes its first snapshot as the baseline. On resume, an unchanged
// snapshot can still be followed by the catch-up emission, so that emission is a baseline too.
@Composable
internal fun rememberStreamEntryScope(parts: List<ChatMessagePart>): StreamEntryScope? {
    val rowKey = LocalStreamTailKey.current ?: return null
    val placement = LocalStreamTailPlacement.current ?: return null
    val foreground = LocalStreamForeground.current ?: return null
    val epoch = foreground.value
    val observation = remember(rowKey) { EntryObservation() }
    val continuous = observation.epoch === epoch
    val unchanged = observation.parts === parts
    val waiting = unchanged && (observation.awaitingSnapshot || !continuous)
    val eligible = continuous && !observation.awaitingSnapshot
    SideEffect {
        observation.epoch = epoch
        observation.parts = parts
        observation.awaitingSnapshot = waiting
    }
    return if (eligible && epoch != null) {
        remember(placement, rowKey, foreground, epoch) { StreamEntryScope(placement, rowKey, foreground, epoch) }
    } else null
}

private class EntryObservation {
    var epoch: Any? = null
    var parts: List<ChatMessagePart>? = null
    var awaitingSnapshot = false
}

@Composable
internal fun Modifier.streamBlockEntry(scope: StreamEntryScope? = LocalStreamBlockEntry.current): Modifier {
    // Only a newly composed slot is eligible. Recomposition of a visible block never re-arms it.
    val entry = remember { scope }
    return if (entry == null) this else then(StreamBlockElement(entry))
}

private data class StreamBlockElement(val scope: StreamEntryScope) : ModifierNodeElement<StreamBlockNode>() {
    override fun create() = StreamBlockNode(scope)
    override fun update(node: StreamBlockNode) { node.entry = scope }
}

internal class StreamBlockNode(var entry: StreamEntryScope) : Modifier.Node(), LayoutModifierNode {
    private var presented = false

    override fun onReset() {
        entry.placement.remove(this)
        presented = true
    }
    override fun onDetach() { entry.placement.remove(this) }

    fun present() {
        if (presented || !isAttached) return
        presented = true
        invalidateMeasurement()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        if (!presented && !entry.isCurrent) presented = true
        if (presented) return layout(child.width, child.height) { child.placeRelative(0, 0) }
        if (!isLookingAhead && child.height > 0) entry.placement.stage(this@StreamBlockNode)
        return layout(constraints.constrainWidth(0), constraints.constrainHeight(0)) {}
    }
}

// New blocks from one tail join one next-frame placement. Releasing their measurements
// inside the scroll mutation lets the lazy list measure them against the bottom in one pass.
internal class StreamTailPlacement(
    private val list: LazyListState,
    private val follow: FollowState,
    private val touch: ListTouchFlag,
    private val scope: CoroutineScope,
    private val isReading: () -> Boolean = { false },
) {
    private var remeasurement: Remeasurement? = null
    val measureModifier: Modifier = object : RemeasurementModifier {
        override fun onRemeasurementAvailable(remeasurement: Remeasurement) {
            this@StreamTailPlacement.remeasurement = remeasurement
        }
    }
    val bottomPadding: Int get() = list.layoutInfo.afterContentPadding
    val viewportHeight: Int get() = list.layoutInfo.let { it.viewportEndOffset - it.afterContentPadding }
    val protectsHomeRead: Boolean get() = follow.protectsHomeRead
    val hasSpace: Boolean get() = list.layoutInfo.let { layout ->
        (layout.lastItemOverhangPx(layout.afterContentPadding.toFloat()) ?: 0f) < 0f
    }
    fun considerGrowth(height: Int, smallAppend: Boolean = false) {
        if (!follow.protectsHomeRead || !follow.isFollowing || height <= 0) return
        val viewport = viewportHeight
        if (viewport <= 0) return
        if (height < viewport / 2) {
            if (smallAppend) follow.finishHomeCatchUp()
            return
        }
        val layout = list.layoutInfo
        val overhang = layout.lastItemOverhangPx(layout.afterContentPadding.toFloat()) ?: return
        if (overhang + height > 0) follow.holdRead()
    }

    fun writing(start: Boolean) { follow.visibleWriters += if (start) 1 else -1 }

    // Source growth is already bounded. Commit its measurement and ordinary relative follow
    // inside one mutation so no pre-draw can see the new height at the old scroll position.
    suspend fun commitTextGrowth(rowKey: String, commit: () -> Unit) {
        val measure = remeasurement
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull()
        if (measure == null || !follow.isFollowing || isReading() || touch.touching || list.isScrollInProgress ||
            last?.key != rowKey || last.index != list.layoutInfo.totalItemsCount - 1) {
            commit()
            return
        }
        var committed = false
        try {
            list.scrollOrYield {
                scroll {
                    commit()
                    committed = true
                    measure.forceRemeasure()
                    val growth = list.layoutInfo.lastItemOverhangPx(bottomPadding.toFloat())
                    if (growth != null && growth.isFinite() && growth > 0f) scrollBy(growth)
                }
            }
        } finally {
            if (!committed) commit()
        }
    }

    private val pending = linkedSetOf<StreamBlockNode>()
    private var job: Job? = null

    fun stage(block: StreamBlockNode) {
        pending.add(block)
        if (job?.isActive == true) return
        job = scope.launch {
            do {
                withFrameNanos {}
                val batch = pending.toList()
                pending.clear()
                place(batch)
            } while (pending.isNotEmpty())
        }
    }

    fun remove(block: StreamBlockNode) { pending.remove(block) }

    @OptIn(ExperimentalFoundationApi::class)
    private suspend fun place(batch: List<StreamBlockNode>) {
        try {
            if (!list.isScrollInProgress && anchorIndex(batch) != null) list.scrollOrYield {
                scroll {
                    val index = anchorIndex(batch)
                    batch.forEach(StreamBlockNode::present)
                    if (index != null) LazyLayoutScrollScope(list, this).snapToItem(index, TailScrollOffset)
                }
            }
        } finally {
            batch.forEach(StreamBlockNode::present)
        }
    }

    private fun anchorIndex(batch: List<StreamBlockNode>): Int? {
        if (!follow.isFollowing || touch.touching) return null
        val layout = list.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return null
        return last.index.takeIf { index ->
            index == layout.totalItemsCount - 1 &&
                batch.any { it.isAttached && it.entry.isCurrent && it.entry.rowKey == last.key }
        }
    }
}
