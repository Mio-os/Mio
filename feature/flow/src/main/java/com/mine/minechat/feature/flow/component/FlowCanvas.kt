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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.FlowStartPos
import com.mine.minechat.feature.flow.R

/**
 * 流程画布（#65 主编辑器）：空白单指拖 = 平移、双指 = 缩放；点空白 = 该处加节点并开配置；
 * 点节点 = 配置弹窗、长按 = 删除确认、拖卡 = 摆位（松手落库）；从**出点**拖线到目标**入点** = 建边
 * （落点先判入点热区、卡体兜底；路由标签经点边标签编辑）。
 *
 * 端点语义（2026-11-03 用户裁定）：起点卡只有底出点，「最终输出」卡只有顶入点，
 * 普通节点顶入点 + 底出点——连线方向在图上自解释。
 *
 * 坐标口径：[FlowNode.x]/[FlowNode.y] 为画布 dp；缩放/平移经 `graphicsLayer` 作用于整个内容层。
 * **在飞拖拽**：卡片按 [livePos]（落库坐标 + 拖拽增量）位移，连线锚点/标签胶囊共用同一函数——
 * 三处同口径，拖动时线随卡实时移动（此前锚点只读落库坐标 ⇒ 松手才对齐）。
 */
@Composable
internal fun FlowCanvas(
    graph: FlowGraph,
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

    // ★ 手势块防陈旧（真机实证 2026-11-02）：pointerInput(node.id) 的 key 永不变 ⇒ 块捕获旧值；
    // rememberUpdatedState 让手势 lambda 永远取最新节点 / 最新图。
    val currentGraph by rememberUpdatedState(graph)

    fun dpOf(px: Float): Float = px / density.density
    fun toCanvasDp(screenPx: Offset): Offset = Offset(
        (screenPx.x - pan.x) / scale / density.density,
        (screenPx.y - pan.y) / scale / density.density,
    )

    /** 在飞位置 = 落库坐标 + 拖拽增量（卡片 / 锚点 / 胶囊唯一口径；读 state ⇒ 拖动时自动失效重绘）。 */
    fun livePos(id: String): Offset? = currentGraph.nodes.firstOrNull { it.id == id }?.let { n ->
        if (draggingId == id) Offset(n.x + dragDelta.x, n.y + dragDelta.y) else Offset(n.x, n.y)
    }
    fun sourceAnchor(id: String): Offset = if (id == FLOW_START) {
        Offset(FlowStartPos.first + FlowStartW.value / 2, FlowStartPos.second + FlowStartH.value)
    } else {
        livePos(id)?.let { Offset(it.x + FlowNodeW.value / 2, it.y + FlowNodeH.value) } ?: Offset.Zero
    }
    fun targetAnchor(id: String): Offset = if (id == FLOW_END) {
        flowEndPos(currentGraph).let { Offset(it.first + FlowEndW.value / 2, it.second) }
    } else {
        livePos(id)?.let { Offset(it.x + FlowNodeW.value / 2, it.y) } ?: Offset.Zero
    }
    fun finishConnect() {
        val from = connectFrom ?: return
        dropTarget(currentGraph, from, connectCursor)?.let { onConnect(from, it) }
        connectFrom = null
    }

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
            EdgeLayer(currentGraph, connectFrom, connectCursor, ::sourceAnchor, ::targetAnchor)
            FlowStartCard(
                portModifier = Modifier.pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { connectFrom = FLOW_START; connectCursor = sourceAnchor(FLOW_START) },
                        onDrag = { change, amount ->
                            change.consume(); connectCursor += Offset(dpOf(amount.x), dpOf(amount.y))
                        },
                        onDragEnd = { finishConnect() },
                        onDragCancel = { connectFrom = null },
                    )
                },
                label = stringResource(R.string.flow_start_label),
                // 空点击吞掉：点卡体不应在卡片底下加节点
                modifier = Modifier
                    .offset(FlowStartPos.first.dp, FlowStartPos.second.dp)
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            graph.nodes.forEach { node ->
                key(node.id) {
                    val currentNode by rememberUpdatedState(node)
                    FlowNodeCard(
                        node = node,
                        subtitle = nodeSubtitle(node),
                        portModifier = Modifier.pointerInput(node.id) {
                            detectDragGestures(
                                onDragStart = {
                                    connectFrom = currentNode.id; connectCursor = sourceAnchor(currentNode.id)
                                },
                                onDrag = { change, amount ->
                                    change.consume(); connectCursor += Offset(dpOf(amount.x), dpOf(amount.y))
                                },
                                onDragEnd = { finishConnect() },
                                onDragCancel = { connectFrom = null },
                            )
                        },
                        modifier = Modifier
                            .offset(livePos(node.id)!!.x.dp, livePos(node.id)!!.y.dp)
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
            val endPos = flowEndPos(currentGraph)
            FlowEndCard(
                label = stringResource(R.string.flow_end_label),
                modifier = Modifier
                    .offset(endPos.first.dp, endPos.second.dp)
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            graph.edges.forEach { edge ->
                if (edge.to != FLOW_END && graph.nodes.none { it.id == edge.to }) return@forEach
                val from = sourceAnchor(edge.from)
                val to = targetAnchor(edge.to)
                FlowEdgeChip(
                    text = edge.route.ifBlank { stringResource(R.string.flow_edge_edit) },
                    onClick = { onEdgeTap(edge) },
                    modifier = Modifier
                        .offset(((from.x + to.x) / 2 - 30).dp, ((from.y + to.y) / 2 - 10).dp),
                )
            }
        }
    }
}

/**
 * 拖线落点：入点热区优先（按「点」连线的直觉），节点卡体 / 终点卡体兜底（手指粗）。
 * 返回目标 id（节点 id 或 [FLOW_END]）；落空 = null。
 */
private fun dropTarget(graph: FlowGraph, from: String, cursor: Offset): String? {
    val candidates = graph.nodes.filter { it.id != from }
    candidates.firstOrNull { portHit(it.x + FlowNodeW.value / 2, it.y, cursor) }?.let { return it.id }
    val end = flowEndPos(graph)
    if (portHit(end.first + FlowEndW.value / 2, end.second, cursor)) return FLOW_END
    candidates.firstOrNull { nodeBounds(it).inflate(8f).contains(cursor) }?.let { return it.id }
    val endRect = Rect(end.first, end.second, end.first + FlowEndW.value, end.second + FlowEndH.value).inflate(8f)
    return if (endRect.contains(cursor)) FLOW_END else null
}

/** 端口命中：以端口中心为圆心的热区（[PortHitRadius]，比视觉点大）。 */
private fun portHit(cx: Float, cy: Float, point: Offset): Boolean =
    (point - Offset(cx, cy)).getDistance() <= PortHitRadius

/** 边绘制层：底出点 → 顶入点三次贝塞尔 + 箭头；连接预览 = 虚线跟手。 */
@Composable
private fun EdgeLayer(
    graph: FlowGraph,
    connectFrom: String?,
    connectCursor: Offset,
    sourceAnchor: (String) -> Offset,
    targetAnchor: (String) -> Offset,
) {
    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant
    val activeColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        fun px(v: Float) = v * d
        graph.edges.forEach { edge ->
            if (edge.to != FLOW_END && graph.nodes.none { it.id == edge.to }) return@forEach
            val from = sourceAnchor(edge.from)
            val to = targetAnchor(edge.to)
            val color = if (edge.route.isNotBlank()) activeColor else lineColor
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
