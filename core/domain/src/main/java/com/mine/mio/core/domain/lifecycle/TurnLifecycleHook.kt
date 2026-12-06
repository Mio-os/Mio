package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 轮次内活动事实：任意插入点运行期间上报给监听者/投影层（如「正在检索资料」「正在生成配图」）。
data class TurnActivity(
    val hookId: String,
    val stage: String,
    val label: String,
)

// 轮次级插入点共享上下文（纯数据 + 懒取历史口）。
data class TurnLifecycleContext(
    val runId: String?,
    val sessionId: String,
    val replyId: String?,
    val identity: TurnIdentity,
    val assistant: Assistant,
    val config: SessionConfig,
    val input: List<ChatMessagePart>,
    val modelId: String = config.chatModelId,
    val isMainSession: Boolean = true,
    val history: suspend () -> List<ChatMessage> = { emptyList() },
    val reportActivity: (TurnActivity?) -> Unit = {},
    val attributes: MutableMap<String, Any?> = linkedMapOf(),
)

data class TurnBeforeContext(
    val turn: TurnLifecycleContext,
    val accumulatedMaterials: List<ChatMessagePart>,
    val accumulatedAttachments: List<ChatMessagePart>,
    val accumulatedPromptAdditions: List<String>,
    val accumulatedModelImages: List<String>,
)

sealed interface TurnBeforeResult {
    data class Continue(
        val materials: List<ChatMessagePart> = emptyList(),
        val attachments: List<ChatMessagePart> = emptyList(),
        val promptAdditions: List<String> = emptyList(),
        val modelImages: List<String> = emptyList(),
        val overrideInputText: String? = null,
    ) : TurnBeforeResult

    // 短路主执行体，直接把 reply 送入 afterTurn 与提交链路。
    data class ShortCircuit(val reply: List<ChatMessagePart>) : TurnBeforeResult

    companion object {
        val PASS: TurnBeforeResult = Continue()
    }
}

// 轮次即将自然收口时的判定输入（对齐 DsHerness agent/turn-stopping 与 ZCode Stop hook）。
data class TurnStoppingInput(
    val turn: TurnLifecycleContext,
    val step: Int,
    val continuationCount: Int,
    val lastAssistantText: String,
    val toolCallCount: Int,
)

sealed interface TurnStoppingResult {
    data object AllowStop : TurnStoppingResult
    // 要求主循环在同一轮次内追加这条指示继续跑下一步（如自动复查、调用生图工具配图）。
    data class Continue(val prompt: String, val reason: String? = null) : TurnStoppingResult
}

data class TurnAfterContext(
    val turn: TurnLifecycleContext,
    val candidate: List<ChatMessagePart>,
    val materials: List<ChatMessagePart>,
)

sealed interface TurnAfterResult {
    data object Keep : TurnAfterResult
    data class Append(val parts: List<ChatMessagePart>) : TurnAfterResult
    data class Replace(val parts: List<ChatMessagePart>) : TurnAfterResult
}

data class TurnCommittedContext(
    val sessionId: String,
    val replyId: String,
    val parts: List<ChatMessagePart>,
    val source: RunSource?,
    val context: RunContext,
)

data class TurnErrorContext(
    val turn: TurnLifecycleContext,
    val error: Throwable,
    val aborted: Boolean = false,
)

// 会话彻底空闲沉降通知（P2-5：对齐 Pi agent_settled；主运行与必需子代理全部收口且无待排水项时触发）。
data class TurnSettledContext(
    val sessionId: String,
    val lastRunId: String,
    val terminalState: String,
    val assistantId: String? = null,
)

// 轮次级可插拔钩子：内置扩展与 JS 插件统一实现本契约，内核不再写死具体业务。
interface TurnLifecycleHook {
    val id: String
    val priority: Int get() = 100

    // onTurnCommitted 的执行模式：FOREGROUND 同步非阻塞回调；BACKGROUND 交由宿主托管作用域异步执行。
    val committedExecutionMode: HookExecutionMode get() = HookExecutionMode.FOREGROUND

    fun appliesTo(context: TurnLifecycleContext): Boolean = true

    suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult = TurnBeforeResult.PASS

    // 主循环即将结束前（无工具调用）的续跑判定点；返回 Continue 时同轮续跑（受循环上限保护）。
    suspend fun onTurnStopping(context: TurnStoppingInput): TurnStoppingResult = TurnStoppingResult.AllowStop

    suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult = TurnAfterResult.Keep

    // 回复落库提交后的通知点：FOREGROUND 模式必须快速非阻塞；BACKGROUND 模式可走 suspend 覆写 onTurnCommittedAsync。
    fun onTurnCommitted(context: TurnCommittedContext) {}

    // 托管后台提交后钩子：committedExecutionMode == BACKGROUND 时由运行时作用域异步调度并隔离异常。
    suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
        onTurnCommitted(context)
    }

    // 回合异常失败或中止时的终局通知点（不得抛错阻断原异常传播）。
    suspend fun onTurnError(context: TurnErrorContext) = Unit

    // 会话彻底空闲沉降通知（主运行 + 级联/必需子代理全部结束且队列已空，后台收尾清理/通知专用）。
    suspend fun onTurnSettled(context: TurnSettledContext) = Unit
}

// beforeTurn 链执行汇总。
data class TurnBeforeOutcome(
    val shortCircuitReply: List<ChatMessagePart>? = null,
    val materials: List<ChatMessagePart> = emptyList(),
    val attachments: List<ChatMessagePart> = emptyList(),
    val promptAdditions: List<String> = emptyList(),
    val modelImages: List<String> = emptyList(),
    val overrideInputText: String? = null,
)

// 轮次级插入点执行管道：按优先级依次执行匹配钩子，统一维护活动状态、审计事实与产物汇聚。
class TurnLifecyclePipeline(
    private val hooks: List<TurnLifecycleHook>,
    private val onRecord: (HookExecutionRecord) -> Unit = {},
) {

    fun isEmpty(): Boolean = hooks.isEmpty()

    suspend fun runBeforeTurn(context: TurnLifecycleContext): TurnBeforeOutcome {
        if (hooks.isEmpty()) return TurnBeforeOutcome()
        val materials = mutableListOf<ChatMessagePart>()
        val attachments = mutableListOf<ChatMessagePart>()
        val promptAdditions = mutableListOf<String>()
        val modelImages = mutableListOf<String>()
        var overrideInputText: String? = null
        for (hook in hooks) {
            if (!hook.appliesTo(context)) continue
            val started = System.nanoTime()
            val outcome = try {
                hook.beforeTurn(
                    TurnBeforeContext(
                        turn = context,
                        accumulatedMaterials = materials.toList(),
                        accumulatedAttachments = attachments.toList(),
                        accumulatedPromptAdditions = promptAdditions.toList(),
                        accumulatedModelImages = modelImages.toList(),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "turn/before", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            when (outcome) {
                is TurnBeforeResult.ShortCircuit -> {
                    record(hook.id, "turn/before", HookOutcome.BLOCKED, started, summarizeShortCircuit(outcome.reply), context.sessionId, context.runId)
                    return TurnBeforeOutcome(
                        shortCircuitReply = outcome.reply,
                        materials = materials.toList(),
                        attachments = attachments.distinct(),
                        promptAdditions = promptAdditions.toList(),
                        modelImages = modelImages.distinct(),
                        overrideInputText = overrideInputText,
                    )
                }
                is TurnBeforeResult.Continue -> {
                    record(hook.id, "turn/before", HookOutcome.COMPLETED, started, summarizeBeforeContinue(outcome), context.sessionId, context.runId)
                    materials += outcome.materials
                    attachments += outcome.attachments
                    promptAdditions += outcome.promptAdditions
                    modelImages += outcome.modelImages
                    outcome.overrideInputText?.let { overrideInputText = it }
                }
            }
        }
        return TurnBeforeOutcome(
            materials = materials.toList(),
            attachments = attachments.distinct(),
            promptAdditions = promptAdditions.toList(),
            modelImages = modelImages.distinct(),
            overrideInputText = overrideInputText,
        )
    }

    suspend fun runTurnStopping(input: TurnStoppingInput): TurnStoppingResult {
        if (hooks.isEmpty()) return TurnStoppingResult.AllowStop
        val turn = input.turn
        for (hook in hooks) {
            if (!hook.appliesTo(turn)) continue
            val started = System.nanoTime()
            val result = try {
                hook.onTurnStopping(input)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "turn/stopping", HookOutcome.FAILED, started, t.message, turn.sessionId, turn.runId)
                MineLog.w("TurnLifecyclePipeline", "onTurnStopping failed for ${hook.id}", t)
                TurnStoppingResult.AllowStop
            } finally {
                turn.reportActivity(null)
            }
            if (result is TurnStoppingResult.Continue) {
                val summary = result.reason?.takeIf { it.isNotBlank() }
                    ?: result.prompt.trim().take(200).ifBlank { "continue" }
                record(hook.id, "turn/stopping", HookOutcome.BLOCKED, started, summary, turn.sessionId, turn.runId)
                return result
            }
            record(hook.id, "turn/stopping", HookOutcome.COMPLETED, started, null, turn.sessionId, turn.runId)
        }
        return TurnStoppingResult.AllowStop
    }

    suspend fun runAfterTurn(
        context: TurnLifecycleContext,
        candidate: List<ChatMessagePart>,
        materials: List<ChatMessagePart> = emptyList(),
        preparedAttachments: List<ChatMessagePart> = emptyList(),
    ): List<ChatMessagePart> {
        var current = candidate + preparedAttachments.filterNot { it in candidate }
        if (hooks.isEmpty()) return current
        for (hook in hooks) {
            if (!hook.appliesTo(context)) continue
            val started = System.nanoTime()
            val decision = try {
                hook.afterTurn(TurnAfterContext(context, current, materials))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "turn/after", HookOutcome.FAILED, started, t.message, context.sessionId, context.runId)
                throw t
            } finally {
                context.reportActivity(null)
            }
            val detail = when (decision) {
                TurnAfterResult.Keep -> null
                is TurnAfterResult.Append -> "追加 ${decision.parts.size} 项内容"
                is TurnAfterResult.Replace -> "改写回复内容"
            }
            record(hook.id, "turn/after", HookOutcome.COMPLETED, started, detail, context.sessionId, context.runId)
            current = when (decision) {
                TurnAfterResult.Keep -> current
                is TurnAfterResult.Append -> current + decision.parts.filterNot { it in current }
                is TurnAfterResult.Replace -> decision.parts
            }
        }
        return current
    }

    fun notifyCommitted(context: TurnCommittedContext, backgroundScope: CoroutineScope? = null) {
        for (hook in hooks) {
            if (hook.committedExecutionMode == HookExecutionMode.BACKGROUND && backgroundScope != null) {
                backgroundScope.launch {
                    val started = System.nanoTime()
                    try {
                        hook.onTurnCommittedAsync(context)
                        record(hook.id, "turn/committed", HookOutcome.COMPLETED, started, "async", context.sessionId, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        record(hook.id, "turn/committed", HookOutcome.FAILED, started, t.message, context.sessionId, null)
                        MineLog.w("TurnLifecyclePipeline", "background onTurnCommitted failed for ${hook.id}", t)
                    }
                }
            } else {
                val started = System.nanoTime()
                try {
                    hook.onTurnCommitted(context)
                    record(hook.id, "turn/committed", HookOutcome.COMPLETED, started, null, context.sessionId, null)
                } catch (t: Throwable) {
                    record(hook.id, "turn/committed", HookOutcome.FAILED, started, t.message, context.sessionId, null)
                    MineLog.w("TurnLifecyclePipeline", "onTurnCommitted failed for ${hook.id}", t)
                }
            }
        }
    }

    suspend fun runTurnError(context: TurnErrorContext) {
        for (hook in hooks) {
            if (!hook.appliesTo(context.turn)) continue
            val started = System.nanoTime()
            try {
                hook.onTurnError(context)
                record(hook.id, "turn/error", HookOutcome.COMPLETED, started, if (context.aborted) "aborted" else null, context.turn.sessionId, context.turn.runId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "turn/error", HookOutcome.FAILED, started, t.message, context.turn.sessionId, context.turn.runId)
                MineLog.w("TurnLifecyclePipeline", "onTurnError failed for ${hook.id}", t)
            }
        }
    }

    suspend fun runTurnSettled(context: TurnSettledContext) {
        for (hook in hooks) {
            val started = System.nanoTime()
            try {
                hook.onTurnSettled(context)
                record(hook.id, "turn/settled", HookOutcome.COMPLETED, started, context.terminalState, context.sessionId, context.lastRunId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                record(hook.id, "turn/settled", HookOutcome.FAILED, started, t.message, context.sessionId, context.lastRunId)
                MineLog.w("TurnLifecyclePipeline", "onTurnSettled failed for ${hook.id}", t)
            }
        }
    }

    // 统一将轮次级 onTurnStopping 适配为步级 AgentHook，消除调用端内联匿名桥接样板。
    fun asStopAgentHook(turnContext: TurnLifecycleContext): com.mine.mio.core.domain.tool.AgentHook =
        object : com.mine.mio.core.domain.tool.AgentHook {
            override suspend fun onTurnStopping(
                context: com.mine.mio.core.domain.tool.TurnStoppingContext,
            ): com.mine.mio.core.domain.tool.TurnStoppingDecision {
                val res = runTurnStopping(
                    TurnStoppingInput(
                        turn = turnContext,
                        step = context.step,
                        continuationCount = context.continuationCount,
                        lastAssistantText = context.lastAssistantText,
                        toolCallCount = context.toolCallCount,
                    ),
                )
                return when (res) {
                    TurnStoppingResult.AllowStop -> com.mine.mio.core.domain.tool.TurnStoppingDecision.AllowStop
                    is TurnStoppingResult.Continue -> com.mine.mio.core.domain.tool.TurnStoppingDecision.Continue(
                        injectedMessage = com.mine.mio.core.model.PromptMessage(
                            role = "user",
                            texts = listOf(RuntimeReminderEnvelope.wrap(res.prompt)),
                        ),
                        reason = res.reason,
                    )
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
        runId: String?,
    ) {
        onRecord(
            HookExecutionRecord(
                hookId = hookId,
                event = event,
                outcome = outcome,
                durationMs = (System.nanoTime() - startedNano) / 1_000_000,
                detail = detail?.take(400),
                sessionId = sessionId,
                runId = runId,
            ),
        )
    }

    private fun summarizeShortCircuit(reply: List<ChatMessagePart>): String {
        val preview = reply.filterIsInstance<ChatMessagePart.Text>()
            .joinToString("\n") { it.content }
            .trim()
        return if (preview.isBlank()) "已直接返回回复" else preview.take(300)
    }

    private fun summarizeBeforeContinue(outcome: TurnBeforeResult.Continue): String? {
        val items = mutableListOf<String>()
        if (outcome.promptAdditions.isNotEmpty()) {
            val preview = outcome.promptAdditions.joinToString("\n").trim().take(240)
            items += if (preview.isNotBlank()) "注入 ${outcome.promptAdditions.size} 段上下文：$preview" else "注入 ${outcome.promptAdditions.size} 段上下文"
        }
        if (outcome.materials.isNotEmpty()) {
            val preview = outcome.materials.filterIsInstance<ChatMessagePart.Text>()
                .joinToString("\n") { it.content }
                .trim()
                .take(240)
            items += if (preview.isNotBlank()) "附加 ${outcome.materials.size} 项资料：$preview" else "附加 ${outcome.materials.size} 项资料"
        }
        if (outcome.attachments.isNotEmpty()) items += "附带 ${outcome.attachments.size} 个附件"
        if (outcome.modelImages.isNotEmpty()) items += "附带 ${outcome.modelImages.size} 张参考图"
        if (!outcome.overrideInputText.isNullOrBlank()) items += "改写本轮输入"
        return items.takeIf { it.isNotEmpty() }?.joinToString("；")
    }

    companion object {
        val EMPTY = TurnLifecyclePipeline(emptyList())
    }
}
