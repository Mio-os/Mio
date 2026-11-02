package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.feature.flow.FlowStartPos
import com.mine.minechat.feature.flow.R
/**
 * 流程画布（#65 M4 主编辑器）：空白单指拖 = 平移、双指 = 缩放；点空白 = 该处加节点并开配置；
 * 点节点 = 配置弹窗、长按 = 删除确认、拖卡 = 摆位（松手落库）；从端口拖线到目标卡 = 建无条件边
 * （标签/兜底经点边标签编辑）。边的绘制 = 底中央 → 顶中央贝塞尔 + 箭头（n8n 方向语义）。
 *
 * 坐标口径：[FlowNode.x]/[FlowNode.y] 为画布 dp；缩放/平移经 `graphicsLayer` 作用于整个内容层，
 * 子件收到的手势坐标天然是画布本地空间（无需逐件除 scale）。
 */
@Composable
internal fun FlowCanvas(
    graph: FlowGraph,
    tools: List<ToolDefinition>,
    onNodeTap: (FlowNode) -> Unit,
    onNodeLongPress: (FlowNode) -> Unit,
    onEdgeTap: (FlowEdge) -> Unit,
    onAddNodeAt: (Float, Float) -> Unit,
    onMoveNode: (String, Float, Float) -> Unit,
    onConnect: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var scale by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) } // 屏幕像素
    var connectFrom by remember { mutableStateOf<String?>(null) } // 节点 id 或 START
    var connectCursor by remember { mutableStateOf(Offset.Zero) } // 画布 dp
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) } // 画布 dp

    // ★ 手势块的捕获防陈旧（真机实证 2026-11-02：pointerInput(node.id) 的 key 永不变 ⇒ 块从创建刻
    // 起捕获旧 node/旧 graph——第二次拖卡 onDragEnd 按「A + 新位移」计算直接漂移；连接锚同理）。
    // rememberUpdatedState 让手势 lambda 读 State 而非捕获值，永远取最新。
    val currentGraph by androidx.compose.runtime.rememberUpdatedState(graph)

    fun toCanvasDp(screenPx: Offset): Offset = Offset(
        (screenPx.x - pan.x) / scale / density.density,
        (screenPx.y - pan.y) / scale / density.density,
    )
    fun dpOf(px: Float): Float = px / density.density
    fun sourceAnchor(id: String): Offset = if (id == FLOW_START) {
        Offset(FlowStartPos.first + FlowStartW.value / 2, FlowStartPos.second + FlowStartH.value)
    } else {
        currentGraph.nodes.firstOrNull { it.id == id }?.let { Offset(it.x + FlowNodeW.value / 2, it.y + FlowNodeH.value) } ?: Offset.Zero
    }
    fun targetAnchor(node: FlowNode): Offset = Offset(node.x + FlowNodeW.value / 2, node.y)

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, panChange, zoom, _ ->
                    if (connectFrom == null && draggingId == null) {
                        scale = (scale * zoom).coerceIn(0.5f, 2.5f)
                        pan += panChange
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    if (connectFrom == null) {
                        val c = toCanvasDp(tap)
                        onAddNodeAt(c.x - FlowNodeW.value / 2, c.y - FlowNodeH.value / 2)
                    }
                }
            },
    ) {
        if (graph.nodes.isEmpty()) {
            Text(
                text = stringResource(R.string.flow_canvas_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer(scaleX = scale, scaleY = scale, translationX = pan.x, translationY = pan.y),
        ) {
            EdgeLayer(graph, connectFrom, connectCursor, ::sourceAnchor, ::targetAnchor)
            FlowStartCard(
                portModifier = Modifier.pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { connectFrom = FLOW_START; connectCursor = sourceAnchor(FLOW_START) },
                        onDrag = { change, amount ->
                            change.consume(); connectCursor += Offset(dpOf(amount.x), dpOf(amount.y))
                        },
                        onDragEnd = {
                            dropConnect(currentGraph, connectFrom, connectCursor, onConnect)
                            connectFrom = null
                        },
                        onDragCancel = { connectFrom = null },
                    )
                },
                label = stringResource(R.string.flow_start_label),
                modifier = Modifier.offset(FlowStartPos.first.dp, FlowStartPos.second.dp),
            )
            graph.nodes.forEach { node ->
                androidx.compose.runtime.key(node.id) {
                    val currentNode by androidx.compose.runtime.rememberUpdatedState(node)
                    val isDragging = draggingId == node.id
                    FlowNodeCard(
                        node = node,
                        subtitle = nodeSubtitle(node, tools),
                        portModifier = Modifier.pointerInput(node.id) {
                            detectDragGestures(
                                onDragStart = { connectFrom = currentNode.id; connectCursor = sourceAnchor(currentNode.id) },
                                onDrag = { change, amount ->
                                    change.consume(); connectCursor += Offset(dpOf(amount.x), dpOf(amount.y))
                                },
                            onDragEnd = {
                                dropConnect(currentGraph, connectFrom, connectCursor, onConnect)
                                connectFrom = null
                            },
                            onDragCancel = { connectFrom = null },
                        )
                    },
                    modifier = Modifier
                        .offset((node.x + if (isDragging) dragDelta.x else 0f).dp, (node.y + if (isDragging) dragDelta.y else 0f).dp)
                        .pointerInput(node.id) {
                            detectDragGestures(
                                onDragStart = { draggingId = currentNode.id; dragDelta = Offset.Zero },
                                onDrag = { change, amount ->
                                    change.consume(); dragDelta += Offset(dpOf(amount.x), dpOf(amount.y))
                                },
                                onDragEnd = {
                                    // currentNode = 最新节点（防陈旧：旧捕获的 node 还停在创建点 ⇒ 漂移）
                                    onMoveNode(currentNode.id, currentNode.x + dragDelta.x, currentNode.y + dragDelta.y)
                                    draggingId = null; dragDelta = Offset.Zero
                                },
                                onDragCancel = { draggingId = null; dragDelta = Offset.Zero },
                            )
                        }
                        .pointerInput(node.id) {
                            detectTapGestures(
                                onTap = { onNodeTap(currentNode) },
                                onLongPress = { onNodeLongPress(currentNode) },
                            )
                        },
                )
                }
            }
            graph.edges.forEach { edge ->
                val from = sourceAnchor(edge.from)
                val to = graph.nodes.firstOrNull { it.id == edge.to }?.let { targetAnchor(it) } ?: return@forEach
                FlowEdgeChip(
                    text = edgeChipLabel(edge),
                    onClick = { onEdgeTap(edge) },
                    modifier = Modifier
                        .offset(((from.x + to.x) / 2 - 30).dp, ((from.y + to.y) / 2 - 10).dp),
                )
            }
        }
    }
}

/** 拖线落点：命中目标卡即建边；落空静默取消。 */
private fun dropConnect(graph: FlowGraph, from: String?, cursor: Offset, onConnect: (String, String) -> Unit) {
    if (from == null) return
    graph.nodes
        .firstOrNull { n -> nodeBounds(n).inflate(8f).contains(cursor) && n.id != from }
        ?.let { onConnect(from, it.id) }
}

@Composable
private fun edgeChipLabel(edge: FlowEdge): String = when (edge.kind) {
    com.mine.minechat.core.model.FlowEdgeKind.TAG -> stringResource(R.string.flow_edge_kind_tag) + "「" + edge.tag + "」"
    com.mine.minechat.core.model.FlowEdgeKind.DEFAULT -> stringResource(R.string.flow_edge_kind_default)
    else -> stringResource(R.string.flow_edge_kind_unconditional)
}

/** 边绘制层：底→顶三次贝塞尔 + 箭头；连接预览 = 虚线跟手。 */
@Composable
private fun EdgeLayer(
    graph: FlowGraph,
    connectFrom: String?,
    connectCursor: Offset,
    sourceAnchor: (String) -> Offset,
    targetAnchor: (FlowNode) -> Offset,
) {
    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant
    val activeColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        fun px(v: Float) = v * d
        graph.edges.forEach { edge ->
            val toNode = graph.nodes.firstOrNull { it.id == edge.to } ?: return@forEach
            val from = sourceAnchor(edge.from)
            val to = targetAnchor(toNode)
            val color = if (edge.kind == com.mine.minechat.core.model.FlowEdgeKind.TAG) activeColor else lineColor
            drawPath(
                color = color,
                path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(px(from.x), px(from.y))
                    cubicTo(
                        px(from.x), px(from.y + 40), px(to.x), px(to.y - 40),
                        px(to.x), px(to.y),
                    )
                },
                style = Stroke(width = 2f * d),
            )
            drawPath(
                color = color,
                path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(px(to.x), px(to.y))
                    lineTo(px(to.x - 5f), px(to.y - 9f))
                    lineTo(px(to.x + 5f), px(to.y - 9f))
                    close()
                },
            )
        }
        if (connectFrom != null) {
            val from = sourceAnchor(connectFrom!!)
            drawPath(
                color = activeColor,
                path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(px(from.x), px(from.y))
                    cubicTo(
                        px(from.x), px(from.y + 40), px(connectCursor.x), px(connectCursor.y - 40),
                        px(connectCursor.x), px(connectCursor.y),
                    )
                },
                style = Stroke(width = 2f * d, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))),
            )
        }
    }
}
