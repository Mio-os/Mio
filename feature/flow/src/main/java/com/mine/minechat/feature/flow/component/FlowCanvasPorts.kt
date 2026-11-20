package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R
import com.mine.minechat.feature.flow.canConnectPorts

private val PortDotSize = 10.dp
private val PortOutline = 1.5.dp

internal fun buildFlowPorts(
    nodes: List<FlowNode>,
    nodePosition: (FlowNode) -> Offset,
    start: Offset,
    startLabel: String,
    end: Offset,
    endLabel: String,
): List<FlowPort> = buildList {
    fun port(id: String, label: String, bounds: Rect, output: Boolean) = FlowPort(
        nodeId = id, label = label, card = bounds, output = output,
        center = Offset(bounds.center.x, if (output) bounds.bottom else bounds.top),
    )
    fun bounds(position: Offset, width: Float, height: Float) = Rect(
        position.x, position.y, position.x + width, position.y + height,
    )
    add(port(FLOW_START, startLabel, bounds(start, FlowStartW.value, FlowStartH.value), output = true))
    for (node in nodes) {
        val card = bounds(nodePosition(node), FlowNodeW.value, FlowNodeH.value)
        val label = node.name.ifBlank { node.id }
        add(port(node.id, label, card, output = false))
        add(port(node.id, label, card, output = true))
    }
    add(port(FLOW_END, endLabel, bounds(end, FlowEndW.value, FlowEndH.value), output = false))
}

internal fun layoutFlowEdges(edges: List<FlowEdge>, ports: List<FlowPort>): List<FlowEdgeLayout> {
    val outputs = ports.filter { it.output }.associateBy { it.nodeId }
    val inputs = ports.filterNot { it.output }.associateBy { it.nodeId }
    return edges.mapNotNull { edge ->
        val source = outputs[edge.from] ?: return@mapNotNull null
        val target = inputs[edge.to] ?: return@mapNotNull null
        FlowEdgeLayout(edge, routeBetween(source, target.center, target))
    }
}

internal fun previewFlowEdge(draft: FlowConnectionDraft, ports: List<FlowPort>): FlowEdgeRoute? {
    val pointer = draft.pointer ?: return null
    val source = ports.firstOrNull { it.output && it.nodeId == draft.from } ?: return null
    val target = draft.target
    return routeBetween(source, target?.center ?: pointer, target)
}

private fun routeBetween(source: FlowPort, end: Offset, target: FlowPort?): FlowEdgeRoute =
    flowEdgeRoute(source.center, end, source.card.width, target?.card?.width ?: 0f, target?.card?.height ?: 0f)

@Composable
internal fun FlowPortAffordances(
    ports: List<FlowPort>,
    graph: FlowGraph,
    connection: FlowCanvasConnection,
    onTap: (FlowPort) -> Unit,
) {
    val from by remember(connection) { derivedStateOf { connection.draft?.from } }
    val target by remember(connection) { derivedStateOf { connection.draft?.target?.nodeId } }
    for (port in ports) {
        key(port.nodeId, port.output) {
            val available = !port.output && from?.let { graph.canConnectPorts(it, port.nodeId) } == true
            val active = if (port.output) from == port.nodeId else target == port.nodeId
            val description = stringResource(
                if (port.output) R.string.flow_output_port else R.string.flow_input_port,
                port.label,
            )
            PortDot(port, description, available, active) { onTap(port) }
        }
    }
}

@Composable
private fun PortDot(port: FlowPort, description: String, available: Boolean, active: Boolean, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val stroke = when {
        active || available -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val fill = when {
        port.output || active -> stroke
        available -> colors.primaryContainer
        else -> colors.surface
    }
    Box(
        Modifier
            .offset(port.center.x.dp - PortDotSize / 2, port.center.y.dp - PortDotSize / 2)
            .size(PortDotSize)
            .background(fill, CircleShape)
            .border(PortOutline, stroke, CircleShape)
            .semantics {
                contentDescription = description
                selected = active
                if (port.output || available) {
                    role = Role.Button
                    onClick {
                        onTap()
                        true
                    }
                }
            },
    )
}
