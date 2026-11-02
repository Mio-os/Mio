package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph

/**
 * 图归一化（M3「最终输出」显式卡落地时对**旧图**的兼容）：
 * 旧图（2026-11-03 前）没有终局边——链尾节点靠「无出边」隐式收口。
 * 载入时给每个这样的终端节点补一条 → [FLOW_END] 的终局边（只补一次：已有终局边即原样返回）。
 * 纯函数，落库由调用方决定（编辑页载入时一并 save）。
 */
object FlowGraphNormalizer {

    fun ensureEnd(graph: FlowGraph): FlowGraph {
        if (graph.nodes.isEmpty() || graph.edges.any { it.to == FLOW_END }) return graph
        val fromIds = graph.edges.map { it.from }.toSet()
        val terminals = graph.nodes.filter { it.id !in fromIds }
        if (terminals.isEmpty()) return graph // 全有出边 = 有环图，交给验证器报环
        return graph.copy(edges = graph.edges + terminals.map { FlowEdge(from = it.id, to = FLOW_END) })
    }
}
