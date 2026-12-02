package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// 子代理启动前置钩子上下文（P0-3：对齐 Pi/Claude Code SubagentStart）。
data class SubagentStartContext(
    val sessionId: String,
    val parentSessionId: String?,
    val assistantId: String?,
    val title: String,
    val modelId: String,
    val source: RunSource,
    val input: List<ChatMessagePart>,
    val rolePromptOverride: String? = null,
    val maxSteps: Int? = null,
    val allowedToolNames: Set<String>? = null,
)

// 子代理启动前裁决：允许放行、阻断派发、或改写输入/角色提示/步数上限。
sealed interface SubagentStartDecision {
    data object Allow : SubagentStartDecision
    data class Block(val reason: String) : SubagentStartDecision
    data class Modify(
        val overrideInputText: String? = null,
        val rolePromptOverride: String? = null,
        val maxSteps: Int? = null,
    ) : SubagentStartDecision
}

data class SubagentStartOutcome(
    val blockedReason: String? = null,
    val input: List<ChatMessagePart>,
    val rolePromptOverride: String? = null,
    val maxSteps: Int? = null,
)

// 子代理终态结算钩子上下文（P0-3：对齐 SubagentEnd）。
data class SubagentEndContext(
    val sessionId: String,
    val parentSessionId: String?,
    val assistantId: String?,
    val title: String,
    val status: String,
    val resultText: String,
    val error: String? = null,
    val durationMs: Long,
)

// 子代理生命周期可插拔钩子：内置策略与 JS 插件统一实现，全平台共享。
interface SubagentLifecycleHook {
    val id: String
    val priority: Int get() = 100

    suspend fun onSubagentStart(context: SubagentStartContext): SubagentStartDecision =
        SubagentStartDecision.Allow

    suspend fun onSubagentEnd(context: SubagentEndContext) = Unit
}

// 子代理生命周期执行管道：记录每条 HookExecutionRecord 审计事实并隔离 onSubagentEnd 异常。
class SubagentLifecyclePipeline(
    private val hooks: List<SubagentLifecycleHook>,
    private val onRecord: (HookExecutionRecord) -> Unit = {},
) {
    fun isEmpty(): Boolean = hooks.isEmpty()

    suspend fun runStart(context: SubagentStartContext): SubagentStartOutcome {
        if (hooks.isEmpty()) {
            return SubagentStartOutcome(
                input = context.input,
                rolePromptOverride = context.rolePromptOverride,
                maxSteps = context.maxSteps,
            )
        }
        var currentInput = context.input
        var currentRole = context.rolePromptOverride
        var currentMaxSteps = context.maxSteps
        for (hook in hooks) {
            val started = System.nanoTime()
            val cur = context.copy(
                input = currentInput,
                rolePromptOverride = currentRole,
                maxSteps = currentMaxSteps,
            )
            val decision = try {
                hook.onSubagentStart(cur)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "subagent/start", HookOutcome.FAILED, started, t.message, context.sessionId)
                MineLog.w("SubagentLifecyclePipeline", "onSubagentStart failed for ${hook.id}", t)
                SubagentStartDecision.Allow
            }
            when (decision) {
                SubagentStartDecision.Allow -> {
                    record(hook.id, "subagent/start", HookOutcome.COMPLETED, started, null, context.sessionId)
                }
                is SubagentStartDecision.Block -> {
                    record(hook.id, "subagent/start", HookOutcome.BLOCKED, started, decision.reason, context.sessionId)
                    return SubagentStartOutcome(
                        blockedReason = decision.reason,
                        input = currentInput,
                        rolePromptOverride = currentRole,
                        maxSteps = currentMaxSteps,
                    )
                }
                is SubagentStartDecision.Modify -> {
                    decision.overrideInputText?.let { text ->
                        currentInput = listOf(ChatMessagePart.Text(text))
                    }
                    decision.rolePromptOverride?.let { currentRole = it }
                    decision.maxSteps?.let { currentMaxSteps = it }
                    record(hook.id, "subagent/start", HookOutcome.COMPLETED, started, "modified", context.sessionId)
                }
            }
        }
        return SubagentStartOutcome(
            input = currentInput,
            rolePromptOverride = currentRole,
            maxSteps = currentMaxSteps,
        )
    }

    suspend fun runEnd(context: SubagentEndContext) {
        if (hooks.isEmpty()) return
        for (hook in hooks) {
            val started = System.nanoTime()
            try {
                hook.onSubagentEnd(context)
                record(hook.id, "subagent/end", HookOutcome.COMPLETED, started, context.status, context.sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "subagent/end", HookOutcome.FAILED, started, t.message, context.sessionId)
                MineLog.w("SubagentLifecyclePipeline", "onSubagentEnd failed for ${hook.id}", t)
            }
        }
    }

    private fun record(
        hookId: String,
        event: String,
        outcome: HookOutcome,
        startedNano: Long,
        detail: String?,
        sessionId: String?,
    ) {
        onRecord(
            HookExecutionRecord(
                hookId = hookId,
                event = event,
                outcome = outcome,
                durationMs = (System.nanoTime() - startedNano) / 1_000_000,
                detail = detail?.take(200),
                sessionId = sessionId,
            ),
        )
    }

    companion object {
        val EMPTY = SubagentLifecyclePipeline(emptyList())
    }
}
