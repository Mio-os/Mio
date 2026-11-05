package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph

// 图归一化（幂等）：旧图补终局边；起点/终局卡位置只首次补默认值，此后仅用户拖拽可改。纯函数，落库由调用方决定。
object FlowGraphNormalizer {

    fun ensureEnd(graph: FlowGraph): FlowGraph = ensureSpecialPositions(ensureTerminalEdges(graph))

    // 旧图补终局边。
    fun ensureTerminalEdges(graph: FlowGraph): FlowGraph {
        if (graph.nodes.isEmpty() || graph.edges.any { it.to == FLOW_END }) return graph
        val fromIds = graph.edges.map { it.from }.toSet()
        val terminals = graph.nodes.filter { it.id !in fromIds }
        if (terminals.isEmpty()) return graph // 全有出边 = 有环图，交给验证器报环
        return graph.copy(edges = graph.edges + terminals.map { FlowEdge(from = it.id, to = FLOW_END) })
    }

    // 特殊节点位置：只补一次，已定过原样返回。
    fun ensureSpecialPositions(graph: FlowGraph): FlowGraph {
        var g = graph
        if (g.startX == null || g.startY == null) {
            g = g.copy(startX = DefaultStartX, startY = DefaultStartY)
        }
        if (g.nodes.isNotEmpty() && (g.endX == null || g.endY == null)) {
            g = g.copy(endX = g.nodes.minOf { it.x }, endY = g.nodes.maxOf { it.y } + EndGapDp)
        }
        return g
    }

    // 起点卡默认坐标（画布 dp；与 feature 层 FlowStartPos 同值）。
    const val DefaultStartX = 40f
    const val DefaultStartY = 16f

    // 终局卡与内容底部的初始间距（画布 dp）。
    private const val EndGapDp = 160f
}
