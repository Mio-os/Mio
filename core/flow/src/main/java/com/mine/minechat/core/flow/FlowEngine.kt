package com.mine.minechat.core.flow

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessage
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

/**
 * 流程引擎（#65 M1，D13/D14/D15 语义）：
 * - 链调度：START → 节点链 → 终节点（验证器保证纯链）；
 * - 传递统一律：上游收口产出 = 下游输入信物（START 边传用户原始输入）；
 * - 登记簿（D14）：每节点收口产出按名登记，宏 `{{node.<名>.output}}` 可就地引用；
 * - flow 宏（M1 两件）：`{{node.<名>.output}}` / `{{flow.input}}`；`{{node.<名>.fullhistory}}` = 二期；
 * - 节点事件：经 [AgentLoopListener]（宿主转发 KernelEvent/进度）。
 * 执行态 = 内存态（Run 生灭）；session-log 审计由宿主侧 recorder 承担。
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
        while (currentId != null) {
            val node = nodeOf.getValue(currentId)
            listener.onNodeStarted(node.name)
            val history = historySource.history(sessionId, node.history, node.recentTurns)
            val input = node.input?.let { expandFlowMacros(it, ledger, userInput) } ?: token
            val output = collab.run(
                node = node.copy(prompt = expandFlowMacros(node.prompt, ledger, userInput)),
                history = history,
                input = input,
                isFinal = graph.edges.none { it.from == node.id },
                listener = listener,
            )
            ledger[node.name] = output
            listener.onNodeEnded(node.name)
            finalOutput = output
            token = output
            currentId = graph.edges.firstOrNull { it.from == node.id }?.to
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
    }
}
