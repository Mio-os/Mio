package com.mine.mio.feature.chat.message

import androidx.compose.ui.draw.clipToBounds
import com.mine.mio.core.model.ChatRole
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart

internal data class TailChange(val previous: ChatMessage?, val current: ChatMessage, val changed: Boolean)
internal val LocalMainTailId = compositionLocalOf<String?> { null }
internal val LocalPendingTail = compositionLocalOf { false }
internal val LocalTailChange = compositionLocalOf<TailChange?> { null }

@Composable
internal fun rememberTailChange(session: String?, tail: ChatMessage?): TailChange? {
    val seen = remember(session) { LastPresentedTail(tail) }
    val change = remember(session, tail) {
        tail?.let { TailChange(seen.message, it, seen.message !== it) }
    }
    SideEffect { seen.message = tail }
    return change
}

private class LastPresentedTail(var message: ChatMessage?)
private const val VisibleGrowthPerFramePx = 20
private class TailTextMeasure(var height: Int?)

/** Inspect the destination inside the size animation, before either bottom-scroll path runs. */
@Composable
internal fun Modifier.observeTailHeight(change: TailChange?, placement: StreamTailPlacement?, smallAppend: Boolean): Modifier {
    val part = LocalReadPart.current ?: return this
    if (placement == null) return this
    val newPart = change?.changed == true && change.current.id == part.message &&
        (change.previous?.id != part.message || change.previous.parts.getOrNull(part.part) !is ChatMessagePart.Text)
    val measured = remember(part) { TailTextMeasure(if (newPart) 0 else null) }
    return layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        if (!isLookingAhead) {
            val before = measured.height
            if (before != null && change?.changed == true && change.current.id == part.message) {
                placement.considerGrowth(child.height - before, smallAppend)
            }
            measured.height = child.height
        }
        layout(child.width, child.height) { child.placeRelative(0, 0) }
    }
}

/** A newly exposed empty area is written from the source. As soon as the visible area is
 * filled, the remaining source is handed to the ordinary renderer in one pass. */
@Composable
internal fun ReadTailText(text: String, render: @Composable (String, Modifier) -> Unit) {
    val sourcePart = LocalReadPart.current
    val epoch = LocalStreamForeground.current?.value
    val baseline = remember(sourcePart, epoch) { LiveTextDelivery() }
    var observedLiveSource by remember(sourcePart, epoch) { mutableStateOf(false) }
    val protectedReturn = LocalStreamTailPlacement.current?.protectsHomeRead == true
    val liveSource = LocalStreamBlockEntry.current?.isCurrent == true && !protectedReturn
    // The host's Home-return flag can outlive recovery. Once this part has a verified live
    // append, retain that source route through completion within the same observation epoch.
    if (observedLiveSource || liveSource || !LocalHomeReturnPresentation.current && !protectedReturn) {
        if (liveSource && !observedLiveSource) SideEffect { observedLiveSource = true }
        LiveTextSource(text, baseline, render)
        return
    }
    CompositionLocalProvider(LocalLiveTextSource provides remember(baseline) { LiveTextWindow(baseline, null) }) {
        Box(Modifier.onSizeChanged { baseline.height = it.height }) { RestoringTailText(text, render) }
    }
}

@Composable
private fun RestoringTailText(text: String, render: @Composable (String, Modifier) -> Unit) {
    val part = LocalReadPart.current
    val atTail = part != null && LocalMainTailId.current == part.message
    val startedAtTail = remember(part) { atTail }
    val placement = LocalStreamTailPlacement.current
    if ((!startedAtTail && !atTail) || placement == null || part == null) {
        render(text, Modifier.streamContentSize(text))
        return
    }
    val change = if (atTail) LocalTailChange.current else null
    val previous = change?.previous?.takeIf { it.id == part.message }
    val original = (previous?.parts?.getOrNull(part.part) as? ChatMessagePart.Text)?.content.orEmpty()
    val progress = remember(part) { TextProgress() }
    val positions = LocalReadPositions.current
    val foreground = if (com.mine.mio.core.designsystem.component.LocalNavForeground.current) LocalStreamForeground.current?.value else null
    val writer = remember(text, change, foreground) {
        val start = progress.displayed ?: original
        when {
            foreground == null || change?.changed != true || text.length <= start.length -> null
            progress.writer?.done == false && text.startsWith(start) -> progress.writer
            placement.hasSpace && needsVisibleWriting(text, start.length) && text.startsWith(start) -> VisibleWriter(start.length)
            else -> null
        }
    }
    val latest by rememberUpdatedState(text)
    val shown = if (writer != null && writer.count < text.length) text.substring(0, writer.count) else text
    SideEffect { progress.displayed = shown; progress.writer = writer }
    if (writer != null && !writer.done) DisposableEffect(placement) {
        placement.writing(true)
        onDispose { placement.writing(false) }
    }
    if (writer != null) LaunchedEffect(writer) {
        while (writer.count < latest.length) {
            withFrameNanos { }
            val target = latest
            if (!progress.hasBodySpace(positions?.viewport, placement)) {
                placement.considerGrowth(placement.viewportHeight)
                writer.released = true
                writer.count = target.length
            } else {
                val start = writer.count
                var next = start
                repeat(4) {
                    if (next < target.length && (next == start || target[next - 1] != '\n')) {
                        next += Character.charCount(target.codePointAt(next))
                    }
                }
                writer.count = next
            }
        }
        writer.done = true
    }
    val smallAppend = placement.protectsHomeRead && writer == null && original.isNotEmpty() && text.length > original.length &&
        text.startsWith(original) && !needsVisibleWriting(text, original.length)
    val measure = Modifier.observeTailHeight(change, placement, smallAppend)
    val incremental = writer != null && !writer.released
    val edge = if (incremental) Modifier.onGloballyPositioned { progress.body = it }.clipToBounds() else Modifier
    Box(edge.then(VisibleWritingSize(incremental))) {
        if (shown.isNotEmpty()) {
            val motion = if (writer == null) Modifier.streamContentSize(shown) else Modifier
            render(shown, motion.then(measure))
        }
    }
}

// Only the short prefix currently being written participates in this measurement.
private data class VisibleWritingSize(val active: Boolean) : ModifierNodeElement<WritingNode>() {
    override fun create() = WritingNode(active)
    override fun update(node: WritingNode) { node.active = active }
}

private class WritingNode(var active: Boolean) : Modifier.Node(), LayoutModifierNode {
    private var height = 0
    private var target = 0
    private var frame: Job? = null
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): androidx.compose.ui.layout.MeasureResult {
        val child = measurable.measure(constraints)
        if (isLookingAhead) return layout(child.width, child.height) { child.placeRelative(0, 0) }
        target = child.height
        if (!active || target <= height) height = target
        else if (height == 0) height = minOf(target, 1)
        return layout(child.width, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            child.placeRelative(0, 0)
            if (active && height < target && frame?.isActive != true) frame = coroutineScope.launch {
                withFrameNanos { }
                if (active) {
                    height = minOf(target, height + VisibleGrowthPerFramePx)
                    invalidateMeasurement()
                }
            }
        }
    }
}

private class TextProgress(var displayed: String? = null, var writer: VisibleWriter? = null) {
    var body: LayoutCoordinates? = null

    fun hasBodySpace(viewport: LayoutCoordinates?, placement: StreamTailPlacement): Boolean {
        val box = body
        if (viewport == null || !viewport.isAttached || box == null || !box.isAttached) return placement.hasSpace
        val bottom = viewport.localPositionOf(box, Offset(0f, box.size.height.toFloat())).y
        return bottom < viewport.size.height - placement.bottomPadding
    }
}

private class VisibleWriter(start: Int) {
    var count by mutableIntStateOf(start)
    var released by mutableStateOf(false)
    var done by mutableStateOf(false)
}

// Small deltas stay on the regular stream. Width-dependent wrapping and rich layout are
// also checked at their actual measured height by observeTailHeight.
internal fun pendingTailGrowth(shown: ChatMessage?, target: ChatMessage?): Boolean {
    if (target?.role != ChatRole.Assistant || shown === target) return false
    if (shown?.id != target.id) return true
    if (shown.parts === target.parts) return false
    return target.parts.withIndex().any { (index, part) ->
        if (part !is ChatMessagePart.Text) return@any false
        val old = (shown.parts.getOrNull(index) as? ChatMessagePart.Text)?.content
        val start = old?.length ?: 0
        part.content.length > start && needsVisibleWriting(part.content, start)
    }
}

private fun needsVisibleWriting(text: String, start: Int): Boolean =
    text.length - start >= 64 || (start until text.length).count { text[it] == '\n' } >= 3
