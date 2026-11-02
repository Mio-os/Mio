package com.mine.minechat.core.flow

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode

/** 协作执行口（宿主注入：一场节点协作 = 一次受限 AgentLoop；伪 assistant 复用 SIMPLE 管线）。 */
fun interface FlowCollabRunner {
    /**
     * 跑一场节点协作。
     * @param node 节点（prompt 已展开 flow 宏；历史/输入由本调用方给全）
     * @param history 历史段（引擎按节点策略取好；NONE = 空表）
     * @param input 输入消息（上游信物或展开后的自定义文本；null = 无输入）
     * @param isFinal 终节点 = true（收口产出落库由实现负责）
     * @return 收口产出文本（登记簿按节点名登记 + 传给下游）
     */
    suspend fun run(node: FlowNode, history: List<ChatMessage>, input: String?, isFinal: Boolean, listener: AgentLoopListener): String
}

/** 历史取段口（宿主注入：按策略取会话树历史段；RECENT(k) = 链尾 k 轮）。 */
fun interface FlowHistorySource {
    suspend fun history(sessionId: String, strategy: FlowHistory, recentTurns: Int): List<ChatMessage>
}

/** 运行期执行失败（分支无路可走等）= 可读异常，fail-closed。 */
class FlowExecutionException(message: String) : IllegalStateException(message)

/**
 * 流程引擎（#65 M1/M2，D13/D14/D15 语义）：
 * - 链调度：START → 节点 → …（验证器保证 DAG；分支节点按 [ROUTE:标签] 选边）；
 * - 传递统一律：上游收口产出 = 下游输入信物（START 边传用户原始输入）；
 * - 登记簿（D14）：每节点收口产出按名登记，宏 `{{node.<名>.output}}` 可就地引用；
 * - flow 宏（M1 两件）：`{{node.<名>.output}}` / `{{flow.input}}`；`{{node.<名>.fullhistory}}` = 二期；
 * - **分支（M2）**：出度>1 的节点 = 分支节点——引擎在其提示词尾注入【分支路由】指令，
 *   收口产出里解析 `[ROUTE:标签]`（取最后一个；全角冒号容忍），**剥离标记后**登记/下传；
 *   未命中回落默认边（route 空）；两者皆无 = [FlowExecutionException] 可读失败。
 * - 节点事件：经 [AgentLoopListener]（宿主转发 KernelEvent/进度）。
 * 执行态 = 内存态（Run 生灭）；session-log 审计由宿主侧承担。
 */
class FlowEngine(
    private val collab: FlowCollabRunner,
    private val historySource: FlowHistorySource,
) {

    /** 一次流程 Run：验证 → 链走 → 每节点五槽组装 → 协作 → 登记 → 终局返回收口产出。 */
    suspend fun execute(graph: FlowGraph, sessionId: String, userInput: String?, listener: AgentLoopListener): String {
        FlowGraphValidator.validate(graph)
        val ledger = mutableMapOf<String, String>()
        val nodeOf = graph.nodes.associateBy { it.id }
        var currentId: String? = graph.edges.first { it.from == FLOW_START }.to
        var token: String? = userInput
        var finalOutput: String = ""
        // 步数保险丝：DAG 里链长 ≤ 节点数；超出 = 验证器漏网的异常图，fail-closed 不裸奔
        var steps = 0
        while (currentId != null && currentId != FLOW_END) {
            if (steps++ > graph.nodes.size) throw FlowExecutionException("执行步数超过节点数，疑似存在环——已中止")
            val node = nodeOf.getValue(currentId)
            val outEdges = graph.edges.filter { it.from == node.id }
            // 终局边（→最终输出）= 本节点产出即最终答案（验证器保证它是唯一出口）
            val endEdge = outEdges.firstOrNull { it.to == FLOW_END }
            listener.onNodeStarted(node.name)
            val history = historySource.history(sessionId, node.history, node.recentTurns)
            val input = node.input?.let { expandFlowMacros(it, ledger, userInput) } ?: token
            val branch = outEdges.size > 1
            val prompt = buildString {
                append(expandFlowMacros(node.prompt, ledger, userInput))
                if (branch) {
                    val labels = outEdges.map { it.route.trim() }.filter { it.isNotBlank() }
                    append("\n\n【分支路由】完成回答后，在最末尾单独一行输出：[ROUTE:标签]，标签必须从这些里选一个：${labels.joinToString(" / ")}")
                }
            }
            val raw = collab.run(
                node = node.copy(prompt = prompt),
                history = history,
                input = input,
                isFinal = endEdge != null,
                listener = listener,
            )
            val output = ROUTE_MARK.replace(raw, "").trim()
            ledger[node.name] = output
            listener.onNodeEnded(node.name)
            finalOutput = output
            token = output
            currentId = when {
                endEdge != null -> FLOW_END
                outEdges.isEmpty() -> null
                outEdges.size == 1 -> outEdges.single().to
                else -> {
                    val chosen = ROUTE_MARK.findAll(raw).lastOrNull()?.groupValues?.get(1)?.trim()
                    outEdges.firstOrNull { it.route.trim().isNotBlank() && it.route.trim() == chosen }?.to
                        ?: outEdges.firstOrNull { it.route.isBlank() }?.to
                        ?: throw FlowExecutionException(
                            "节点「${node.name}」是分支节点，但产出没有可用的 [ROUTE:标签]（或标签不匹配任何出边），且没有默认边——已中止"
                        )
                }
            }
        }
        return finalOutput
    }

    /** flow 宏展开（D14/D15：node.X.output + flow.input；未命中原样保留可见——ST 宏同款语义）。 */
    internal fun expandFlowMacros(text: String, ledger: Map<String, String>, userInput: String?): String =
        text.replace(NODE_OUTPUT) { m ->
            ledger[m.groupValues[1]] ?: m.value
        }.replace(FLOW_INPUT) { userInput ?: it.value }

    private companion object {
        private val NODE_OUTPUT = Regex("""\{\{node\.([^}.]+)\.output}}""")
        private val FLOW_INPUT = Regex("""\{\{flow\.input}}""")
        /** 分支路由标记：`[ROUTE:标签]`（全角冒号/空格容忍；只认行内标记，剥离后才进登记簿）。 */
        private val ROUTE_MARK = Regex("""\[\s*ROUTE\s*[:：]\s*([^\]\n]+?)\s*]""")
    }
}
