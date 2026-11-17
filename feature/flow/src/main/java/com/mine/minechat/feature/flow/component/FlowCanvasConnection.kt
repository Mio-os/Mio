package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.feature.flow.canConnectPorts

private const val PortTouchRadius = 24f
private const val CardDropInset = 8f

internal data class FlowPort(
    val nodeId: String,
    val label: String,
    val center: Offset,
    val card: Rect,
    val output: Boolean,
)

internal data class FlowConnectionDraft(
    val from: String,
    val pointer: Offset? = null,
    val target: FlowPort? = null,
)

internal class FlowCanvasConnection {
    var draft by mutableStateOf<FlowConnectionDraft?>(null)
        private set

    fun touchPort(ports: List<FlowPort>, graph: FlowGraph, position: Offset, scale: Float): FlowPort? {
        val from = draft?.from
        return ports.asSequence()
            .filter { it.output || (from != null && graph.canConnectPorts(from, it.nodeId)) }
            .nearestWithin(position, PortTouchRadius / scale)
    }

    fun tap(port: FlowPort, connect: (String, String) -> Unit) {
        if (port.output) {
            draft = if (draft?.from == port.nodeId) null else FlowConnectionDraft(port.nodeId)
        } else {
            finish(port, connect)
        }
    }

    fun drag(from: String, position: Offset, ports: List<FlowPort>, graph: FlowGraph, scale: Float) {
        val candidates = ports.asSequence().filter { !it.output && graph.canConnectPorts(from, it.nodeId) }
        val target = candidates.nearestWithin(position, PortTouchRadius / scale)
            ?: candidates.filter { it.card.inflate(CardDropInset).contains(position) }
                .minByOrNull { (it.center - position).getDistanceSquared() }
        draft = FlowConnectionDraft(from, position, target)
    }

    fun release(connect: (String, String) -> Unit) = finish(draft?.target, connect)

    fun cancel() {
        draft = null
    }

    private fun finish(target: FlowPort?, connect: (String, String) -> Unit) {
        val from = draft?.from
        cancel()
        if (from != null && target != null) connect(from, target.nodeId)
    }
}

private fun Sequence<FlowPort>.nearestWithin(position: Offset, radius: Float): FlowPort? {
    val nearest = minByOrNull { (it.center - position).getDistanceSquared() } ?: return null
    return nearest.takeIf { (it.center - position).getDistanceSquared() <= radius * radius }
}

internal fun Modifier.flowPortGestures(
    hitPort: (Offset, IntSize) -> FlowPort?,
    onTap: (FlowPort) -> Unit,
    onDrag: (FlowPort, Offset, IntSize) -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.isConsumed) return@awaitEachGesture
        val port = hitPort(down.position, size) ?: return@awaitEachGesture
        down.consume()
        var dragged = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.id != down.id && it.pressed }) break
                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                if (pointer.isConsumed) break
                pointer.consume()
                val overSlop = (pointer.position - down.position).getDistance() >= viewConfiguration.touchSlop
                if (!pointer.pressed) {
                    if (dragged) {
                        onDrag(port, pointer.position, size)
                        onRelease()
                        dragged = false
                    } else if (!overSlop) {
                        onTap(port)
                    }
                    break
                }
                if (port.output && (dragged || overSlop)) {
                    dragged = true
                    onDrag(port, pointer.position, size)
                }
            }
        } finally {
            if (dragged) onCancel()
        }
    }
}
