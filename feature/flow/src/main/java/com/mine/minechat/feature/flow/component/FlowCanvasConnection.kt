package com.mine.minechat.feature.flow.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
