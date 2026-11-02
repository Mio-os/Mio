package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph

/**
 * 图归一化（三件事，均幂等）：
 * ① **终局边**：旧图（2026-11-03 前）没有终局边——链尾节点靠「无出边」隐式收口；
 *    载入时给每个这样的终端节点补一条 → [FLOW_END] 的边（已有终局边即跳过）。
 * ② **起点卡位置**：未定过填默认值；定过原样保留。
 * ③ **终局卡位置**：首次按「内容底部 + 一屏间距」算一次并写进 payload。
 * ②③ 都只补一次——**系统永不自动移动特殊节点**，此后只有用户拖拽才会改坐标。
 * 纯函数，落库由调用方决定。
 */
object FlowGraphNormalizer {

    fun ensureEnd(graph: FlowGraph): FlowGraph = ensureSpecialPositions(ensureTerminalEdges(graph))

    /** ① 旧图补终局边。 */
    fun ensureTerminalEdges(graph: FlowGraph): FlowGraph {
        if (graph.nodes.isEmpty() || graph.edges.any { it.to == FLOW_END }) return graph
        val fromIds = graph.edges.map { it.from }.toSet()
        val terminals = graph.nodes.filter { it.id !in fromIds }
        if (terminals.isEmpty()) return graph // 全有出边 = 有环图，交给验证器报环
        return graph.copy(edges = graph.edges + terminals.map { FlowEdge(from = it.id, to = FLOW_END) })
    }

    /** ②③ 特殊节点位置：各自只补一次，已定过即原样返回（用户拖到哪儿就永久留在哪儿）。 */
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

    /** 起点卡默认坐标（画布 dp；与 feature 层 FlowStartPos 同值）。 */
    const val DefaultStartX = 40f
    const val DefaultStartY = 16f

    /** 终局卡与内容底部的初始间距（画布 dp）。 */
    private const val EndGapDp = 160f
}
