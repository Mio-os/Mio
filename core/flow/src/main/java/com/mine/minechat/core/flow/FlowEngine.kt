package com.mine.minechat.core.flow

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.FlowNodePhase
import com.mine.minechat.core.model.FlowNodeProgress
import com.mine.minechat.core.model.FlowTaskExecution

// 协作执行口：宿主注入，一场节点协作 = 一次受限 AgentLoop。
fun interface FlowCollabRunner {
    // 跑一场节点协作：input = 上游信物或展开后的自定义文本；routeHint = 分支路由指令（分支节点非空，
    // 由宿主拼进提示词管线末段）；isFinal = 终节点（收口落库由实现负责）。返回收口产出文本。
    suspend fun run(node: FlowNode, history: List<ChatMessage>, input: String?, isFinal: Boolean, routeHint: String?, listener: AgentLoopListener, infoResults: List<FlowTaskExecution>): String
}

// 历史取段口：宿主注入，按策略取会话树历史段（RECENT(k) = 链尾 k 轮）。
fun interface FlowHistorySource {
    suspend fun history(sessionId: String, strategy: FlowHistory, recentTurns: Int): List<ChatMessage>
}

// 运行期执行失败（分支无路可走等）：可读异常，fail-closed。
class FlowExecutionException(message: String) : IllegalStateException(message)

// 流程引擎：START → 节点 → … 链调度（DAG），上游收口产出 = 下游输入信物；每节点产出按名登记供宏 {{node.X.output}}/{{flow.input}} 引用。
// 节点提示词管线由 presetId 决定（空 = 会话原预设）；分支节点由宿主按 routeHint 注入【分支路由】指令，
// 模型按 [ROUTE:标签] 选边（剥离标记后登记/下传），未命中回落默认边，皆无即抛异常。
class FlowEngine(
    private val collab: FlowCollabRunner,
    private val historySource: FlowHistorySource,
    private val parallelInfo: ParallelInfoStage? = null,
    private val onProgress: suspend (FlowNodeProgress) -> Unit = {},
) {

    // 一次流程 Run：验证 → 链走 → 协作 → 登记 → 终局返回收口产出。
    suspend fun execute(graph: FlowGraph, sessionId: String, userInput: String?, listener: AgentLoopListener): String {
        FlowGraphValidator.validate(graph)
        val ledger = mutableMapOf<String, String>()
        val nodeOf = graph.nodes.associateBy { it.id }
        var currentId: String? = graph.edges.first { it.from == FLOW_START }.to
        var token: String? = userInput
        var finalOutput: String = ""
        // 步数保险丝：DAG 链长 ≤ 节点数，超出即中止
        var steps = 0
        while (currentId != null && currentId != FLOW_END) {
            if (steps++ > graph.nodes.size) throw FlowExecutionException("执行步数超过节点数，疑似存在环——已中止")
            val node = nodeOf.getValue(currentId)
            val outEdges = graph.edges.filter { it.from == node.id }
            // 终局边 = 本节点产出即最终答案（验证器保证唯一出口）
            val endEdge = outEdges.firstOrNull { it.to == FLOW_END }
            listener.onNodeStarted(node.name)
            val history = historySource.history(sessionId, node.history, node.recentTurns)
            var input = node.input?.let { expandFlowMacros(it, ledger, userInput) } ?: token
            val infoResults = if (node.parallelTasks.isNotEmpty()) {
                onProgress(FlowNodeProgress(node.id, FlowNodePhase.PARALLEL))
                requireNotNull(parallelInfo) { "并行信息执行器未装配" }
                    .execute(node, history, "原始任务：${userInput.orEmpty()}\n当前阶段输入：${token.orEmpty()}")
            } else emptyList()
            // 旧输入槽中的结果宏只保留名称引用，正文统一进入独立 assistant 历史。
            infoResults.forEach { input = input?.replace("{{info.${it.name}.output}}", "【${it.name}】") }
            val branch = outEdges.size > 1
            val routeHint = if (branch) {
                val labels = outEdges.map { it.route.trim() }.filter { it.isNotBlank() }
                "【分支路由】完成回答后，在最末尾单独一行输出：[ROUTE:标签]，标签必须从这些里选一个：${labels.joinToString(" / ")}"
            } else {
                null
            }
            onProgress(FlowNodeProgress(node.id, FlowNodePhase.MAIN))
            val raw = collab.run(
                node = node,
                history = history,
                input = input,
                isFinal = endEdge != null,
                routeHint = routeHint,
                listener = listener,
                infoResults = infoResults,
            )
            val output = ROUTE_MARK.replace(raw, "").trim()
            ledger[node.name] = output
            listener.onNodeEnded(node.name)
            finalOutput = output
            token = output
            when {
                endEdge != null -> {
                    onProgress(FlowNodeProgress(node.id, FlowNodePhase.DONE))
                    currentId = FLOW_END
                }
                !branch -> {
                    currentId = outEdges.single().to
                    onProgress(FlowNodeProgress(node.id, FlowNodePhase.ADVANCING, currentId))
                }
                else -> {
                    val chosen = ROUTE_MARK.findAll(raw).lastOrNull()?.groupValues?.get(1)?.trim()
                    val edge = outEdges.firstOrNull { it.route.trim().isNotBlank() && it.route.trim() == chosen }
                        ?: outEdges.firstOrNull { it.route.isBlank() }
                        ?: throw FlowExecutionException(
                            "节点「${node.name}」是分支节点，但产出没有可用的 [ROUTE:标签]（或标签不匹配任何出边），且没有默认边——已中止"
                        )
                    currentId = edge.to
                    onProgress(FlowNodeProgress(node.id, FlowNodePhase.ROUTED, edge.to, edge.route.trim()))
                }
            }
        }
        return finalOutput
    }

    // flow 宏展开：node.X.output + flow.input；未命中原样保留。
    internal fun expandFlowMacros(text: String, ledger: Map<String, String>, userInput: String?): String =
        text.replace(NODE_OUTPUT) { m ->
            ledger[m.groupValues[1]] ?: m.value
        }.replace(FLOW_INPUT) { userInput ?: it.value }

    private companion object {
        // Android ICU 要求右花括号也显式转义，桌面 JVM 接受未转义的写法。
        private val NODE_OUTPUT = Regex("""\{\{node\.([^}.]+)\.output\}\}""")
        private val FLOW_INPUT = Regex("""\{\{flow\.input\}\}""")
        // 分支路由标记 [ROUTE:标签]（全角冒号容忍），剥离后才进登记簿。
        private val ROUTE_MARK = Regex("""\[\s*ROUTE\s*[:：]\s*([^\]\n]+?)\s*]""")
    }
}
