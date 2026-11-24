package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val LiveTextGrowthPerFramePx = 20
private const val InitialTextUnits = 4
private const val MaxSourceSliceUnits = 64
internal val LocalLiveTextSource = compositionLocalOf<LiveTextWindow?> { null }

/** Source/parse delivery is separate from layout. A frame cannot outrun the current parse. */
internal class LiveTextDelivery {
    var source: String? = null
    var total = 0
    var presented = 0
    var measured = 0
    var settled = true
    var nextUnits = InitialTextUnits
    var height: Int? = null

    fun canAdvance(latest: String): Boolean = source?.let(latest::startsWith) == true &&
        settled && measured >= presented
}

internal class LiveTextWriter(start: Int, val placement: StreamTailPlacement, val rowKey: String) {
    var count by mutableIntStateOf(start)
    var done by mutableStateOf(false)
}

internal class LiveTextWindow(val delivery: LiveTextDelivery, val writer: LiveTextWriter?) {
    val limit: Int? get() = writer?.count
    fun presented(source: String, total: Int) {
        delivery.source = source
        delivery.total = total
        delivery.presented = limit?.coerceAtMost(total) ?: total
    }
    fun measuredText(layout: TextLayoutResult) {
        if (writer == null || layout.lineCount == 0) return
        val line = layout.lineCount - 1
        val units = layout.getLineEnd(line, visibleEnd = true) - layout.getLineStart(line)
        val width = kotlin.math.abs(layout.getLineRight(line) - layout.getLineLeft(line))
        if (units <= 0 || width <= 0) return
        val unitWidth = width / units
        val available = layout.layoutInput.constraints.maxWidth.toFloat()
        val remaining = ((available - width) / unitWidth).toInt().coerceAtLeast(0)
        // Amortize the parse/layout hand-off across two measured rows, still a small source slice.
        delivery.nextUnits = (remaining + 2 * (available / unitWidth).toInt().coerceAtMost(MaxSourceSliceUnits))
            .coerceIn(InitialTextUnits, MaxSourceSliceUnits)
    }
}

private class TextSourceObservation(val delivery: LiveTextDelivery, foreground: Any?) {
    var source: String? = delivery.source
    var epoch: Any? = if (source == null) null else foreground
    var writer: LiveTextWriter? = null
}

/** Only a verified live append is paced. Initial/restored snapshots retain their natural layout. */
@Composable
internal fun LiveTextSource(text: String, baseline: LiveTextDelivery? = null, render: @Composable (String, Modifier) -> Unit) {
    val part = LocalReadPart.current
    val entry = LocalStreamBlockEntry.current
    val foreground = if (com.mine.mio.core.designsystem.component.LocalNavForeground.current) LocalStreamForeground.current?.value else null
    val observation = remember(part) { TextSourceObservation(baseline ?: LiveTextDelivery(), foreground) }
    val delivery = observation.delivery
    val writer = remember(text, foreground, entry) {
        val before = observation.source
        val appended = before == null || text.length > before.length && text.startsWith(before)
        val continuous = before == null || observation.epoch === foreground
        when {
            foreground == null || !continuous -> null
            observation.writer?.done == false && (before == null || text.startsWith(before)) -> observation.writer
            entry?.isCurrent != true -> null
            appended -> LiveTextWriter(if (before == null) InitialTextUnits else delivery.presented, entry.placement, entry.rowKey)
            else -> null
        }
    }
    SideEffect {
        observation.source = text
        observation.epoch = foreground
        observation.writer = writer
    }
    val latest by rememberUpdatedState(text)
    val window = remember(delivery, writer) { LiveTextWindow(delivery, writer) }
    if (writer != null && !writer.done) {
        DisposableEffect(writer) {
            writer.placement.writing(true)
            onDispose { writer.placement.writing(false) }
        }
        LaunchedEffect(writer) {
            while (true) {
                withFrameNanos { }
                if (!delivery.canAdvance(latest)) continue
                if (writer.count >= delivery.total) {
                    if (delivery.source == latest) { writer.done = true; break }
                    continue
                }
                writer.count = (writer.count + delivery.nextUnits).coerceAtMost(delivery.total)
            }
        }
    }
    CompositionLocalProvider(LocalLiveTextSource provides window) {
        // The child contains only the current small source prefix, never the hidden complete reply.
        Box(Modifier.clipToBounds().then(LiveTextSize(delivery, writer, writer?.count ?: -1))) {
            render(text, Modifier)
        }
    }
}

private data class LiveTextSize(val delivery: LiveTextDelivery, val writer: LiveTextWriter?, val units: Int) : ModifierNodeElement<LiveTextSizeNode>() {
    override fun create() = LiveTextSizeNode(delivery, writer)
    override fun update(node: LiveTextSizeNode) {
        node.delivery = delivery
        node.writer = writer
        node.invalidateMeasurement()
    }
}

private class LiveTextSizeNode(var delivery: LiveTextDelivery, var writer: LiveTextWriter?) : Modifier.Node(), LayoutModifierNode {
    private var height: Int? = delivery.height
    private var target = 0
    private var frame: Job? = null
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): androidx.compose.ui.layout.MeasureResult {
        val child = measurable.measure(constraints)
        if (isLookingAhead) return layout(child.width, child.height) { child.placeRelative(0, 0) }
        target = child.height
        val previous = height
        height = when {
            writer == null -> target
            previous == null -> minOf(target, 1)
            target <= previous -> target
            else -> previous
        }
        val current = checkNotNull(height)
        delivery.height = current
        delivery.measured = delivery.presented
        delivery.settled = current == target
        return layout(child.width, current.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            child.placeRelative(0, 0)
            val source = writer
            if (source != null && current < target && frame?.isActive != true) frame = coroutineScope.launch {
                while (isAttached && writer === source && checkNotNull(height) < target) {
                    withFrameNanos { }
                    source.placement.commitTextGrowth(source.rowKey) {
                        if (isAttached && writer === source) {
                            height = minOf(target, checkNotNull(height) + LiveTextGrowthPerFramePx)
                            invalidateMeasurement()
                        }
                    }
                }
            }
        }
    }
}
