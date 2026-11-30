package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNode

data class FlowBeforeContext(
    val runId: String,
    val sessionId: String,
    val graph: FlowGraph,
    val userInput: String?,
    val reportActivity: (TurnActivity?) -> Unit = {},
    val attributes: MutableMap<String, Any?> = linkedMapOf(),
)

sealed interface FlowBeforeResult {
    data class Continue(val userInput: String? = null, val overrideInput: Boolean = false) : FlowBeforeResult
    data class ShortCircuit(val output: String) : FlowBeforeResult

    companion object {
        val PASS: FlowBeforeResult = Continue()
    }
}

data class FlowNodeContext(
    val runId: String,
    val sessionId: String,
    val graph: FlowGraph,
    val node: FlowNode,
    val input: String?,
    val history: List<ChatMessage>,
    val isFinal: Boolean,
    val ledger: Map<String, String>,
    val reportActivity: (TurnActivity?) -> Unit = {},
    val attributes: MutableMap<String, Any?> = linkedMapOf(),
)

sealed interface FlowNodeBeforeResult {
    data class Continue(
        val input: String? = null,
        val overrideInput: Boolean = false,
        val history: List<ChatMessage>? = null,
    ) : FlowNodeBeforeResult

    // 跳过当前节点模型协作，直接使用指定输出进入路由推进。
    data class SkipNode(val output: String) : FlowNodeBeforeResult

    companion object {
        val PASS: FlowNodeBeforeResult = Continue()
    }
}

data class FlowNodeAfterContext(
    val runId: String,
    val sessionId: String,
    val graph: FlowGraph,
    val node: FlowNode,
    val input: String?,
    val output: String,
    val isFinal: Boolean,
    val chosenRoute: String?,
    val availableRoutes: List<String>,
    val ledger: Map<String, String>,
    val reportActivity: (TurnActivity?) -> Unit = {},
    val attributes: MutableMap<String, Any?> = linkedMapOf(),
)

data class FlowNodeAfterResult(
    val output: String? = null,
    val overrideRoute: String? = null,
) {
    companion object {
        val PASS = FlowNodeAfterResult()
    }
}

data class FlowAfterContext(
    val runId: String,
    val sessionId: String,
    val graph: FlowGraph,
    val userInput: String?,
    val finalOutput: String,
    val ledger: Map<String, String>,
    val reportActivity: (TurnActivity?) -> Unit = {},
    val attributes: MutableMap<String, Any?> = linkedMapOf(),
)

data class FlowAfterResult(
    val finalOutput: String? = null,
) {
    companion object {
        val PASS = FlowAfterResult()
    }
}

// 流程级可插拔钩子：图启动前、节点执行前/后（可改输入/跳节点/改路由）、整图结束后。
interface FlowLifecycleHook {
    val id: String
    val priority: Int get() = 100

    fun appliesTo(graph: FlowGraph, sessionId: String): Boolean = true

    suspend fun beforeFlow(context: FlowBeforeContext): FlowBeforeResult = FlowBeforeResult.PASS

    suspend fun beforeNode(context: FlowNodeContext): FlowNodeBeforeResult = FlowNodeBeforeResult.PASS

    suspend fun afterNode(context: FlowNodeAfterContext): FlowNodeAfterResult = FlowNodeAfterResult.PASS

    suspend fun afterFlow(context: FlowAfterContext): FlowAfterResult = FlowAfterResult.PASS
}

data class FlowBeforeOutcome(
    val userInput: String?,
    val shortCircuitOutput: String? = null,
)

data class FlowNodeBeforeOutcome(
    val input: String?,
    val history: List<ChatMessage>,
    val skippedOutput: String? = null,
)

data class FlowNodeAfterOutcome(
    val output: String,
    val chosenRoute: String?,
)

// 流程级插入点执行管道：按优先级运行匹配的 FlowLifecycleHook，并记录审计事实。
class FlowLifecyclePipeline(
    private val hooks: List<FlowLifecycleHook>,
    private val onRecord: (HookExecutionRecord) -> Unit = {},
) {

    fun isEmpty(): Boolean = hooks.isEmpty()

    suspend fun runBeforeFlow(context: FlowBeforeContext): FlowBeforeOutcome {
        var currentInput = context.userInput
        if (hooks.isEmpty()) return FlowBeforeOutcome(currentInput)
        for (hook in hooks) {
            if (!hook.appliesTo(context.graph, context.sessionId)) continue
            val started = System.nanoTime()
            val result = try {
                hook.beforeFlow(context.copy(userInput = currentInput))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "flow/before", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            when (result) {
                is FlowBeforeResult.ShortCircuit -> {
                    record(hook.id, "flow/before", HookOutcome.BLOCKED, started, "short-circuit", context.sessionId, context.runId)
                    return FlowBeforeOutcome(currentInput, result.output)
                }
                is FlowBeforeResult.Continue -> {
                    record(hook.id, "flow/before", HookOutcome.COMPLETED, started, null, context.sessionId, context.runId)
                    if (result.overrideInput) currentInput = result.userInput
                }
            }
        }
        return FlowBeforeOutcome(currentInput)
    }

    suspend fun runBeforeNode(context: FlowNodeContext): FlowNodeBeforeOutcome {
        var currentInput = context.input
        var currentHistory = context.history
        if (hooks.isEmpty()) return FlowNodeBeforeOutcome(currentInput, currentHistory)
        for (hook in hooks) {
            if (!hook.appliesTo(context.graph, context.sessionId)) continue
            val started = System.nanoTime()
            val result = try {
                hook.beforeNode(context.copy(input = currentInput, history = currentHistory))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "flow/node-before", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            when (result) {
                is FlowNodeBeforeResult.SkipNode -> {
                    record(hook.id, "flow/node-before", HookOutcome.SKIPPED, started, context.node.name, context.sessionId, context.runId)
                    return FlowNodeBeforeOutcome(currentInput, currentHistory, skippedOutput = result.output)
                }
                is FlowNodeBeforeResult.Continue -> {
                    record(hook.id, "flow/node-before", HookOutcome.COMPLETED, started, context.node.name, context.sessionId, context.runId)
                    if (result.overrideInput) currentInput = result.input
                    if (result.history != null) currentHistory = result.history
                }
            }
        }
        return FlowNodeBeforeOutcome(currentInput, currentHistory)
    }

    suspend fun runAfterNode(context: FlowNodeAfterContext): FlowNodeAfterOutcome {
        var currentOutput = context.output
        var currentRoute = context.chosenRoute
        if (hooks.isEmpty()) return FlowNodeAfterOutcome(currentOutput, currentRoute)
        for (hook in hooks) {
            if (!hook.appliesTo(context.graph, context.sessionId)) continue
            val started = System.nanoTime()
            val result = try {
                hook.afterNode(context.copy(output = currentOutput, chosenRoute = currentRoute))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "flow/node-after", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            record(hook.id, "flow/node-after", HookOutcome.COMPLETED, started, context.node.name, context.sessionId, context.runId)
            if (result.output != null) currentOutput = result.output
            if (result.overrideRoute != null) currentRoute = result.overrideRoute
        }
        return FlowNodeAfterOutcome(currentOutput, currentRoute)
    }

    suspend fun runAfterFlow(context: FlowAfterContext): String {
        var current = context.finalOutput
        if (hooks.isEmpty()) return current
        for (hook in hooks) {
            if (!hook.appliesTo(context.graph, context.sessionId)) continue
            val started = System.nanoTime()
            val result = try {
                hook.afterFlow(context.copy(finalOutput = current))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "flow/after", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            record(hook.id, "flow/after", HookOutcome.COMPLETED, started, null, context.sessionId, context.runId)
            if (result.finalOutput != null) current = result.finalOutput
        }
        return current
    }

    private fun record(
        hookId: String,
        event: String,
        outcome: HookOutcome,
        startedNano: Long,
        detail: String?,
        sessionId: String?,
        runId: String?,
    ) {
        onRecord(
            HookExecutionRecord(
                hookId = hookId,
                event = event,
                outcome = outcome,
                durationMs = (System.nanoTime() - startedNano) / 1_000_000,
                detail = detail?.take(200),
                sessionId = sessionId,
                runId = runId,
            ),
        )
    }

    companion object {
        val EMPTY = FlowLifecyclePipeline(emptyList())
    }
}
