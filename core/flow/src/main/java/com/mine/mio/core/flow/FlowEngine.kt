package com.mine.mio.core.flow

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.orchestrate.activityReporter
import com.mine.mio.core.domain.lifecycle.FlowAfterContext
import com.mine.mio.core.domain.lifecycle.FlowBeforeContext
import com.mine.mio.core.domain.lifecycle.FlowLifecyclePipeline
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterContext
import com.mine.mio.core.domain.lifecycle.FlowNodeContext
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.FLOW_END
import com.mine.mio.core.model.FLOW_START
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowHistory
import com.mine.mio.core.model.FlowNode
import com.mine.mio.core.model.FlowNodePhase
import com.mine.mio.core.model.FlowNodeProgress
import com.mine.mio.core.model.FlowTaskExecution

// 协作执行口：宿主注入，一场节点协作 = 一次受限 AgentLoop。
fun interface FlowCollabRunner {
    suspend fun run(
        node: FlowNode,
        history: List<ChatMessage>,
        input: String?,
        isFinal: Boolean,
        routeHint: String?,
        listener: AgentLoopListener,
        infoResults: List<FlowTaskExecution>,
    ): String
}

// 历史取段口：宿主注入，按策略取会话树历史段（RECENT(k) = 链尾 k 轮）。
fun interface FlowHistorySource {
    suspend fun history(sessionId: String, strategy: FlowHistory, recentTurns: Int): List<ChatMessage>
}

// 运行期执行失败（分支无路可走等）：可读异常，fail-closed。
class FlowExecutionException(message: String) : IllegalStateException(message)

// 流程引擎：START → 节点 → … 链调度（DAG），开放可插拔 FlowLifecyclePipeline：
// 图前（beforeFlow）、节点前（beforeNode：改输入/改历史/跳过节点）、节点后（afterNode：改输出/改路由）、图后（afterFlow）。
class FlowEngine(
    private val collab: FlowCollabRunner,
    private val historySource: FlowHistorySource,
    private val parallelInfo: ParallelInfoStage? = null,
    private val onProgress: suspend (FlowNodeProgress) -> Unit = {},
    private val lifecycle: FlowLifecyclePipeline = FlowLifecyclePipeline.EMPTY,
    private val runId: String = "",
) {

    // 一次流程 Run：验证 → 图前钩子 → 节点链走（含节点前后钩子）→ 图后钩子 → 返回终局产出。
    suspend fun execute(graph: FlowGraph, sessionId: String, userInput: String?, listener: AgentLoopListener): String {
        FlowGraphValidator.validate(graph)
        val reportActivity = listener.activityReporter()
        val attributes = linkedMapOf<String, Any?>()
        val beforeFlow = lifecycle.runBeforeFlow(
            FlowBeforeContext(runId, sessionId, graph, userInput, reportActivity, attributes),
        )
        val effectiveUserInput = beforeFlow.userInput
        val shortCircuit = beforeFlow.shortCircuitOutput
        if (shortCircuit != null) {
            return lifecycle.runAfterFlow(
                FlowAfterContext(runId, sessionId, graph, effectiveUserInput, shortCircuit, emptyMap(), reportActivity, attributes),
            )
        }

        val ledger = mutableMapOf<String, String>()
        val nodeOf = graph.nodes.associateBy { it.id }
        var currentId: String? = graph.edges.first { it.from == FLOW_START }.to
        var token: String? = effectiveUserInput
        var finalOutput = ""
        var steps = 0
        while (currentId != null && currentId != FLOW_END) {
            if (steps++ > graph.nodes.size) throw FlowExecutionException("执行步数超过节点数，疑似存在环——已中止")
            val node = nodeOf.getValue(currentId)
            val outEdges = graph.edges.filter { it.from == node.id }
            val endEdge = outEdges.firstOrNull { it.to == FLOW_END }
            listener.onNodeStarted(node.name)
            val baseHistory = historySource.history(sessionId, node.history, node.recentTurns)
            val baseInput = node.input?.let { expandFlowMacros(it, ledger, effectiveUserInput) } ?: token
            val beforeNode = lifecycle.runBeforeNode(
                FlowNodeContext(runId, sessionId, graph, node, baseInput, baseHistory, endEdge != null, ledger.toMap(), reportActivity, attributes),
            )
            var input = beforeNode.input
            val history = beforeNode.history
            val branch = outEdges.size > 1
            val availableRoutes = outEdges.map { it.route.trim() }.filter { it.isNotBlank() }
            val skipped = beforeNode.skippedOutput
            val raw = if (skipped != null) {
                skipped
            } else {
                val infoResults = if (node.parallelTasks.isNotEmpty()) {
                    onProgress(FlowNodeProgress(node.id, FlowNodePhase.PARALLEL))
                    requireNotNull(parallelInfo) { "并行信息执行器未装配" }
                        .execute(node, history, "原始任务：${effectiveUserInput.orEmpty()}\n当前阶段输入：${token.orEmpty()}")
                } else emptyList()
                infoResults.forEach { input = input?.replace("{{info.${it.name}.output}}", "【${it.name}】") }
                val routeHint = if (branch) {
                    "【分支路由】完成回答后，在最末尾单独一行输出：[ROUTE:标签]，标签必须从这些里选一个：${availableRoutes.joinToString(" / ")}"
                } else null
                onProgress(FlowNodeProgress(node.id, FlowNodePhase.MAIN))
                collab.run(
                    node = node,
                    history = history,
                    input = input,
                    isFinal = endEdge != null,
                    routeHint = routeHint,
                    listener = listener,
                    infoResults = infoResults,
                )
            }
            val cleanedOutput = ROUTE_MARK.replace(raw, "").trim()
            val rawChosen = ROUTE_MARK.findAll(raw).lastOrNull()?.groupValues?.get(1)?.trim()
            val afterNode = lifecycle.runAfterNode(
                FlowNodeAfterContext(
                    runId, sessionId, graph, node, input, cleanedOutput, endEdge != null,
                    rawChosen, availableRoutes, ledger.toMap(), reportActivity, attributes,
                ),
            )
            val output = afterNode.output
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
                    val chosen = afterNode.chosenRoute
                    val edge = outEdges.firstOrNull { it.route.trim().isNotBlank() && it.route.trim() == chosen }
                        ?: outEdges.firstOrNull { it.route.isBlank() }
                        ?: throw FlowExecutionException(
                            "节点「${node.name}」是分支节点，但产出没有可用的 [ROUTE:标签]（或标签不匹配任何出边），且没有默认边——已中止",
                        )
                    currentId = edge.to
                    onProgress(FlowNodeProgress(node.id, FlowNodePhase.ROUTED, edge.to, edge.route.trim()))
                }
            }
        }
        return lifecycle.runAfterFlow(
            FlowAfterContext(runId, sessionId, graph, effectiveUserInput, finalOutput, ledger.toMap(), reportActivity, attributes),
        )
    }

    // flow 宏展开：node.X.output + flow.input；未命中原样保留。
    internal fun expandFlowMacros(text: String, ledger: Map<String, String>, userInput: String?): String =
        text.replace(NODE_OUTPUT) { m ->
            ledger[m.groupValues[1]] ?: m.value
        }.replace(FLOW_INPUT) { userInput ?: it.value }

    private companion object {
        private val NODE_OUTPUT = Regex("""\{\{node\.([^}.]+)\.output\}\}""")
        private val FLOW_INPUT = Regex("""\{\{flow\.input\}\}""")
        private val ROUTE_MARK = Regex("""\[\s*ROUTE\s*[:：]\s*([^\]\n]+?)\s*]""")
    }
}
