package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.mine.minechat.core.designsystem.component.graphPortGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R

// 流程画布：单指拖平移、双指缩放；点空白加节点，点节点配置，长按删除，拖卡摆位，出点拖线到入点建边。
@Composable
internal fun FlowCanvas(
    graph: FlowGraph,
    onNodeTap: (FlowNode) -> Unit,
    onNodeLongPress: (FlowNode) -> Unit,
    onEdgeTap: (FlowEdge) -> Unit,
    onAddNodeAt: (Float, Float) -> Unit,
    onMoveNode: (String, Float, Float) -> Unit,
    onMoveStart: (Float, Float) -> Unit,
    onMoveEnd: (Float, Float) -> Unit,
    onConnect: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) } // 屏幕像素
    val connection = remember { FlowCanvasConnection() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) } // 画布 dp
    // 特殊卡拖拽（「用户输入」/「最终输出」卡）
    var specialDragId by remember { mutableStateOf<String?>(null) }
    var specialDragDelta by remember { mutableStateOf(Offset.Zero) }

    // 手势块防陈旧：rememberUpdatedState 让手势 lambda 永远取最新图。
    val currentGraph by rememberUpdatedState(graph)

    fun dpOf(px: Float): Float = px / density.density
    fun toCanvasDp(screenPx: Offset, viewport: IntSize): Offset {
        val pivot = Offset(viewport.width / 2f, viewport.height / 2f)
        return ((screenPx - pan - pivot) / scale + pivot) / density.density
    }

    // 在飞位置 = 落库坐标 + 拖拽增量（卡片 / 锚点 / 胶囊唯一口径）。
    fun livePos(node: FlowNode): Offset {
        val base = Offset(node.x, node.y)
        return if (draggingId == node.id) base + dragDelta else base
    }
    // 起点卡在飞位置（payload + 拖拽增量）。
    fun startPos(): Offset = flowStartPos(currentGraph).let {
        Offset(it.first, it.second).let { base -> if (specialDragId == FLOW_START) base + specialDragDelta else base }
    }

    // 终点卡在飞位置。
    fun endPos(): Offset = flowEndPos(currentGraph).let {
        Offset(it.first, it.second).let { base -> if (specialDragId == FLOW_END) base + specialDragDelta else base }
    }
    val start = startPos()
    val end = endPos()
    val startLabel = stringResource(R.string.flow_start_label)
    val endLabel = stringResource(R.string.flow_end_label)
    val ports = remember(graph.nodes, draggingId, dragDelta, start, end, startLabel, endLabel) {
        buildFlowPorts(graph.nodes, ::livePos, start, startLabel, end, endLabel)
    }
    val currentPorts by rememberUpdatedState(ports)
    val connect by rememberUpdatedState(onConnect)
    val edges = remember(graph.edges, ports) { layoutFlowEdges(graph.edges, ports) }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 画布视口自裁：内容不出屏（翻页器只裁视口不裁单页）
            .clipToBounds()
            .graphPortGestures(
                isOutput = { port: FlowPort -> port.output },
                hitPort = { point, viewport ->
                    connection.touchPort(currentPorts, currentGraph, toCanvasDp(point, viewport), scale)
                },
                onTap = { connection.tap(it, connect) },
                onDrag = { port, point, viewport ->
                    connection.drag(port.nodeId, toCanvasDp(point, viewport), currentPorts, currentGraph, scale)
                },
                onRelease = { connection.release(connect) },
                onCancel = connection::cancel,
            )
            .pointerInput(Unit) {
                detectTransformGestures { _, panChange, zoom, _ ->
                    if (connection.draft?.pointer == null && draggingId == null && specialDragId == null) {
                        scale = (scale * zoom).coerceIn(0.5f, 2.5f)
                        pan += panChange
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    if (connection.draft != null) {
                        connection.cancel()
                    } else {
                        val c = toCanvasDp(tap, size)
                        onAddNodeAt(c.x - FlowNodeW.value / 2, c.y - FlowNodeH.value / 2)
                    }
                }
            },
    ) {
        if (graph.nodes.isEmpty()) {
            Text(
                text = stringResource(R.string.flow_canvas_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                // 内容层不裁：graphicsLayer(clip = true) 裁的是层自己的盒子，缩小时会切内容；裁切交给最外层
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                },
        ) {
            EdgeLayer(edges, ports, connection)
            FlowStartCard(
                label = startLabel,
                // 起点卡：可拖（松手落库）；吞点击（不在卡底加节点）
                modifier = Modifier
                    .offset(start.x.dp, start.y.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { specialDragId = FLOW_START; specialDragDelta = Offset.Zero },
                            onDrag = { change, amount ->
                                change.consume(); specialDragDelta += Offset(dpOf(amount.x), dpOf(amount.y))
                            },
                            onDragEnd = {
                                val base = flowStartPos(currentGraph)
                                onMoveStart(base.first + specialDragDelta.x, base.second + specialDragDelta.y)
                                specialDragId = null; specialDragDelta = Offset.Zero
                            },
                            onDragCancel = { specialDragId = null; specialDragDelta = Offset.Zero },
                        )
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            graph.nodes.forEach { node ->
                key(node.id) {
                    val currentNode by rememberUpdatedState(node)
                    val position = livePos(node)
                    FlowNodeCard(
                        node = node,
                        subtitle = if (node.parallelTasks.isEmpty()) nodeSubtitle(node) else stringResource(R.string.flow_info_badge, node.parallelTasks.size),
                        modifier = Modifier
                            .offset(position.x.dp, position.y.dp)
                            .pointerInput(node.id) {
                                detectDragGestures(
                                    onDragStart = { draggingId = currentNode.id; dragDelta = Offset.Zero },
                                    onDrag = { change, amount ->
                                        change.consume(); dragDelta += Offset(dpOf(amount.x), dpOf(amount.y))
                                    },
                                    onDragEnd = {
                                        // currentNode = 最新节点（防陈旧）
                                        onMoveNode(currentNode.id, currentNode.x + dragDelta.x, currentNode.y + dragDelta.y)
                                        draggingId = null; dragDelta = Offset.Zero
                                    },
                                    onDragCancel = { draggingId = null; dragDelta = Offset.Zero },
                                )
                            }
                            .pointerInput(node.id) {
                                detectTapGestures(
                                    onTap = { connection.cancel(); onNodeTap(currentNode) },
                                    onLongPress = { connection.cancel(); onNodeLongPress(currentNode) },
                                )
                            },
                    )
                }
            }
            FlowEndCard(
                label = endLabel,
                // 终点卡：可拖（松手落库）
                modifier = Modifier
                    .offset(end.x.dp, end.y.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { specialDragId = FLOW_END; specialDragDelta = Offset.Zero },
                            onDrag = { change, amount ->
                                change.consume(); specialDragDelta += Offset(dpOf(amount.x), dpOf(amount.y))
                            },
                            onDragEnd = {
                                val base = flowEndPos(currentGraph)
                                onMoveEnd(base.first + specialDragDelta.x, base.second + specialDragDelta.y)
                                specialDragId = null; specialDragDelta = Offset.Zero
                            },
                            onDragCancel = { specialDragId = null; specialDragDelta = Offset.Zero },
                        )
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            FlowEdgeLabels(edges) { edge ->
                connection.cancel()
                onEdgeTap(edge)
            }
            FlowPortAffordances(ports, graph, connection) { connection.tap(it, connect) }
        }
    }
}
