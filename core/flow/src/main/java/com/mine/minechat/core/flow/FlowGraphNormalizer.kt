package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph

/**
 * 图归一化（两件事，均幂等）：
 * ① **终局边**：旧图（2026-11-03 前）没有终局边——链尾节点靠「无出边」隐式收口；
 *    载入时给每个这样的终端节点补一条 → [FLOW_END] 的边（已有终局边即跳过）。
 * ② **终局卡位置**：首次按「内容底部 + 一屏间距」算一次并写进 payload **定死**——
 *    此后拖动任何节点都不再移动它（用户裁定：特殊节点位置不许自己动）。
 * 纯函数，落库由调用方决定。
 */
object FlowGraphNormalizer {

    fun ensureEnd(graph: FlowGraph): FlowGraph = ensureEndPosition(ensureTerminalEdges(graph))

    /** ① 旧图补终局边。 */
    fun ensureTerminalEdges(graph: FlowGraph): FlowGraph {
        if (graph.nodes.isEmpty() || graph.edges.any { it.to == FLOW_END }) return graph
        val fromIds = graph.edges.map { it.from }.toSet()
        val terminals = graph.nodes.filter { it.id !in fromIds }
        if (terminals.isEmpty()) return graph // 全有出边 = 有环图，交给验证器报环
        return graph.copy(edges = graph.edges + terminals.map { FlowEdge(from = it.id, to = FLOW_END) })
    }

    /** ② 终局卡位置：只补一次（已定过即原样返回）——定过之后任何节点移动都不影响它。 */
    fun ensureEndPosition(graph: FlowGraph): FlowGraph {
        if (graph.nodes.isEmpty() || (graph.endX != null && graph.endY != null)) return graph
        return graph.copy(
            endX = graph.nodes.minOf { it.x },
            endY = graph.nodes.maxOf { it.y } + EndGapDp,
        )
    }

    /** 终局卡与内容底部的初始间距（画布 dp）。 */
    private const val EndGapDp = 160f
}
