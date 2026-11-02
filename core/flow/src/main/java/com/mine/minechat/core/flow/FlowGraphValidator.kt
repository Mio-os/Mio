package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph

/** 装配期验证失败 = 可读异常（fail-closed；ADK GraphValidation 同款语义）。 */
class FlowValidationException(message: String) : IllegalArgumentException(message)

/**
 * 流程图装配期验证器（#65 M1，D13 后链语义）：
 * ① 边端点存在（to 是节点；from 是节点或 START）；
 * ② 无边指向 START；
 * ③ 出度 ≤ 1（M1 纯链——多出边无路由语义无法选择；分支 = M2+ 路由工具后放开）；
 * ④ 无环（链语义天然拒绝一切回边）；
 * ⑤ START 出边恰一条（唯一入口）；START 可达所有节点（无孤岛）。
 */
object FlowGraphValidator {

    fun validate(graph: FlowGraph) {
        val ids = graph.nodes.map { it.id }.toSet()
        if (graph.nodes.isEmpty()) throw FlowValidationException("流程图没有任何节点")
        graph.edges.forEach { edge ->
            if (edge.to == FLOW_START) throw FlowValidationException("不允许有边指向起点（用户输入）")
            if (edge.to !in ids) throw FlowValidationException("边的终点「${edge.to}」不是图里的节点")
            if (edge.from != FLOW_START && edge.from !in ids) throw FlowValidationException("边的起点「${edge.from}」不是图里的节点也不是起点")
        }
        graph.nodes.forEach { node ->
            if (node.id == FLOW_START) throw FlowValidationException("节点 id 不能是保留字 $FLOW_START")
        }
        val outDegree = graph.edges.groupBy { it.from }
        outDegree.forEach { (from, outs) ->
            if (outs.size > 1) throw FlowValidationException("节点「$from」有 ${outs.size} 条出边——M1 只支持一条（每节点至多一个后继）")
        }
        // 环检测：沿出边走，步数超过节点数仍没到终点即有环（链语义）
        val next = graph.edges.firstOrNull { it.from == FLOW_START }?.to
            ?: throw FlowValidationException("起点没有出边——用户输入进不了流程")
        val visited = mutableSetOf<String>()
        var cursor: String? = next
        while (cursor != null) {
            if (cursor !in ids) throw FlowValidationException("链走到未知节点「$cursor」")
            if (cursor in visited) throw FlowValidationException("检测到环（「$cursor」被再次走到）——流程链不允许回头")
            visited.add(cursor)
            val outgoing = graph.edges.filter { it.from == cursor }
            if (outgoing.size > 1) throw FlowValidationException("节点「$cursor」有多条出边")
            cursor = outgoing.singleOrNull()?.to
        }
        val orphans = ids - visited
        if (orphans.isNotEmpty()) throw FlowValidationException("有节点从起点出发到不了：${orphans.joinToString("、")}")
    }
}
