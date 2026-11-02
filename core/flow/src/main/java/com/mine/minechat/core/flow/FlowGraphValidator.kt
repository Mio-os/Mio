package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph

/** 装配期验证失败 = 可读异常（fail-closed；ADK GraphValidation 同款语义）。 */
class FlowValidationException(message: String) : IllegalArgumentException(message)

/**
 * 流程图装配期验证器（#65 M2 分支回归后）：
 * ① 节点非空、id 不撞保留字；边端点存在、无边指向 START；
 * ② START 出边恰一条（唯一入口）；
 * ③ 分支节点（出度>1）：非空 route 标签唯一 + 至多一条默认边（route 空）；
 * ④ 无环（DFS 三色；条件环 = M3 再放开）；
 * ⑤ START 可达所有节点（无孤岛）。
 */
object FlowGraphValidator {

    fun validate(graph: FlowGraph) {
        val ids = graph.nodes.map { it.id }.toSet()
        if (graph.nodes.isEmpty()) throw FlowValidationException("流程图没有任何节点")
        if (ids.size != graph.nodes.size) throw FlowValidationException("存在重复的节点 id")
        graph.nodes.forEach { node ->
            if (node.id == FLOW_START) throw FlowValidationException("节点 id 不能是保留字 $FLOW_START")
        }
        graph.edges.forEach { edge ->
            if (edge.to == FLOW_START) throw FlowValidationException("不允许有边指向起点（用户输入）")
            if (edge.to !in ids) throw FlowValidationException("边的终点「${edge.to}」不是图里的节点")
            if (edge.from != FLOW_START && edge.from !in ids) throw FlowValidationException("边的起点「${edge.from}」不是图里的节点也不是起点")
        }
        val adj = graph.edges.groupBy { it.from }
        adj.forEach { (from, outs) ->
            when {
                from == FLOW_START && outs.size != 1 ->
                    throw FlowValidationException("起点必须恰有一条出边（现在有 ${outs.size} 条）")
                outs.size > 1 -> {
                    val routes = outs.map { it.route.trim() }
                    val labels = routes.filter { it.isNotBlank() }
                    if (labels.size != labels.distinct().size) {
                        throw FlowValidationException("节点「$from」的分支标签有重复：${labels.joinToString("、")}")
                    }
                    if (routes.count { it.isBlank() } > 1) {
                        throw FlowValidationException("节点「$from」有多条默认边（空标签至多一条）")
                    }
                }
            }
        }
        val start = adj[FLOW_START]?.singleOrNull()?.to
            ?: throw FlowValidationException("起点没有出边——用户输入进不了流程")
        // DFS 三色：灰 = 在栈上（再碰 = 环）；黑 = 已完成
        val state = HashMap<String, Int>()
        fun dfs(id: String) {
            when (state[id]) {
                1 -> throw FlowValidationException("检测到环（走回「$id」）——流程链不允许回头（条件环 = M3）")
                2 -> return
            }
            state[id] = 1
            adj[id]?.forEach { dfs(it.to) }
            state[id] = 2
        }
        dfs(start)
        val orphans = ids - state.keys
        if (orphans.isNotEmpty()) throw FlowValidationException("有节点从起点出发到不了：${orphans.joinToString("、")}")
    }
}
