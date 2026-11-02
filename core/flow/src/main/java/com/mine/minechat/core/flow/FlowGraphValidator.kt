package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph

/** 装配期验证失败 = 可读异常（fail-closed；ADK GraphValidation 同款语义）。 */
class FlowValidationException(message: String) : IllegalArgumentException(message)

/**
 * 流程图装配期验证器（#65 M3「最终输出」显式卡后）：
 * ① 节点非空、id 不撞伪节点保留字；边端点存在、无边指向 START、无边离开 END；
 * ② START 出边恰一条（唯一入口）；END 至少一条入边（终局落地）；
 * ③ 每个节点必须有出口（连到下一节点或 END）——旧图由 [FlowGraphNormalizer] 补齐；
 * ④ 终局边（→END）：必须是该节点唯一出口，且不能带路由标签（双出口歧义交 M4 条件环）；
 * ⑤ 分支节点（出度>1，不含终局边）：route 标签唯一 + 至多一条默认边；
 * ⑥ 无环（DFS 三色）；START 可达所有节点（无孤岛）。
 */
object FlowGraphValidator {

    fun validate(graph: FlowGraph) {
        val ids = graph.nodes.map { it.id }.toSet()
        if (graph.nodes.isEmpty()) throw FlowValidationException("流程图没有任何节点")
        if (ids.size != graph.nodes.size) throw FlowValidationException("存在重复的节点 id")
        graph.nodes.forEach { node ->
            if (node.id == FLOW_START || node.id == FLOW_END) {
                throw FlowValidationException("节点 id 不能是保留字 $FLOW_START / $FLOW_END")
            }
        }
        graph.edges.forEach { edge ->
            if (edge.to == FLOW_START) throw FlowValidationException("不允许有边指向起点（用户输入）")
            if (edge.from == FLOW_END) throw FlowValidationException("「最终输出」只能接收，不能连出边")
            if (edge.to != FLOW_END && edge.to !in ids) throw FlowValidationException("边的终点「${edge.to}」不是图里的节点")
            if (edge.from != FLOW_START && edge.from !in ids) {
                throw FlowValidationException("边的起点「${edge.from}」不是图里的节点也不是起点")
            }
        }
        val adj = graph.edges.groupBy { it.from }
        adj.forEach { (from, outs) ->
            when {
                from == FLOW_START && outs.size != 1 ->
                    throw FlowValidationException("起点必须恰有一条出边（现在有 ${outs.size} 条）")
                from == FLOW_END -> Unit // 已在边上逐条拒收
                else -> {
                    val endEdge = outs.firstOrNull { it.to == FLOW_END }
                    if (endEdge != null) {
                        if (outs.size != 1) throw FlowValidationException("节点「$from」连到最终输出的边必须是唯一出口")
                        if (endEdge.route.isNotBlank()) throw FlowValidationException("连到最终输出的边不能有路由标签")
                    }
                    if (outs.size > 1) {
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
        }
        val start = adj[FLOW_START]?.singleOrNull()?.to
            ?: throw FlowValidationException("起点没有出边——用户输入进不了流程")
        // 先查环（环的图往往同时缺终局边——报环比报「没连最终输出」精准得多）
        val state = HashMap<String, Int>()
        fun dfs(id: String) {
            when (state[id]) {
                1 -> throw FlowValidationException("检测到环（走回「$id」）——流程链不允许回头（条件环 = M4）")
                2 -> return
            }
            state[id] = 1
            adj[id]?.forEach { if (it.to != FLOW_END) dfs(it.to) }
            state[id] = 2
        }
        dfs(start)
        graph.nodes.forEach { node ->
            if (adj[node.id].isNullOrEmpty()) {
                throw FlowValidationException("节点「${node.name.ifBlank { node.id }}」没有出口——请连到下一个节点或「最终输出」")
            }
        }
        if (graph.edges.none { it.to == FLOW_END }) {
            throw FlowValidationException("没有节点连到「最终输出」——终局答案无处落地")
        }
        val orphans = ids - state.keys
        if (orphans.isNotEmpty()) throw FlowValidationException("有节点从起点出发到不了：${orphans.joinToString("、")}")
    }
}
