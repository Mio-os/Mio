package com.mine.mio.core.runtime

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.lifecycle.HookRegistration
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.SubagentEndContext
import com.mine.mio.core.domain.lifecycle.SubagentLifecycleHook
import com.mine.mio.core.domain.lifecycle.SubagentStartContext
import com.mine.mio.core.domain.lifecycle.SubagentStartDecision
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnSettledContext
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.CompactBeforeDecision
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PostStepDecision
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolGateDecision
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 统一信号灯桥接器（core:runtime）：
// 以只读被动观察者挂载在 TurnPipelineRegistry 与 HarnessEventBus 上（绝不阻断、绝不改写主链路），
// 将全系统回合 / 步 / 请求 / 工具 / 压缩 / 子代理 / 会话 / custom.* 自定义信号灯统一轻量化发射到 PluginDaemonRunner。
class UnifiedSignalBridge(
    registry: TurnPipelineRegistry,
    private val daemon: PluginDaemonRunner,
    harnessEvents: HarnessEventBus? = null,
) : AutoCloseable {

    private val json = Json { ignoreUnknownKeys = true }
    private val registrations = mutableListOf<HookRegistration>()
    private val busDisposables = mutableListOf<HarnessDisposable>()

    init {
        registrations += registry.registerTurnHook(buildTurnObserver(), HookScope.Global)
        registrations += registry.registerStepHook(STEP_OBSERVER_ID, buildStepObserver(), OBSERVER_PRIORITY, HookScope.Global)
        registrations += registry.registerSubagentHook(buildSubagentObserver(), HookScope.Global)
        registrations += registry.registerSessionHook(buildSessionObserver(), HookScope.Global)
        if (harnessEvents != null) {
            busDisposables += harnessEvents.onRawPrefix("custom.") { eventName, payload, match ->
                val custom = payload as? PluginCustomEventPayload
                val parsedData = when {
                    custom == null -> null
                    else -> runCatching {
                        val elem = json.parseToJsonElement(custom.rawJson)
                        (elem as? JsonObject) ?: buildJsonObject { put("value", elem) }
                    }.getOrElse { buildJsonObject { put("raw", JsonPrimitive(custom.rawJson)) } }
                }
                daemon.emitSignal(
                    PluginRuntimeEvent(
                        type = eventName,
                        sessionId = match.sessionId.orEmpty(),
                        runId = match.runId,
                        assistantId = match.assistantId,
                        sourcePluginId = custom?.sourcePluginId,
                        data = parsedData,
                    ),
                    originPluginId = custom?.sourcePluginId,
                )
            }
        }
    }

    override fun close() {
        registrations.forEach { it.unregister() }
        registrations.clear()
        busDisposables.forEach { it.dispose() }
        busDisposables.clear()
    }

    private fun buildTurnObserver(): TurnLifecycleHook = object : TurnLifecycleHook {
        override val id: String = TURN_OBSERVER_ID
        override val priority: Int = OBSERVER_PRIORITY

        override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_BEFORE,
                    sessionId = context.turn.sessionId,
                    runId = context.turn.runId,
                    assistantId = context.turn.assistant.id,
                    data = buildJsonObject {
                        context.turn.identity.runSource?.let { put("source", it.name) }
                        put("partCount", context.turn.input.size)
                    },
                ),
            )
            return TurnBeforeResult.PASS
        }

        override suspend fun onTurnStopping(context: TurnStoppingInput): TurnStoppingResult {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_STOPPING,
                    sessionId = context.turn.sessionId,
                    runId = context.turn.runId,
                    assistantId = context.turn.assistant.id,
                    data = buildJsonObject { put("continuationCount", context.continuationCount) },
                ),
            )
            return TurnStoppingResult.AllowStop
        }

        override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_AFTER,
                    sessionId = context.turn.sessionId,
                    runId = context.turn.runId,
                    assistantId = context.turn.assistant.id,
                    data = buildJsonObject {
                        put("partCount", context.candidate.size)
                    },
                ),
            )
            return TurnAfterResult.Keep
        }

        override fun onTurnCommitted(context: TurnCommittedContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_COMMITTED,
                    sessionId = context.sessionId,
                    runId = context.context.outputOrigin?.requestId,
                    messageId = context.replyId,
                    data = buildJsonObject {
                        context.source?.let { put("source", it.name) }
                        put("partCount", context.parts.size)
                    },
                ),
                originPluginId = context.context.outputOrigin?.consumerId,
            )
        }

        override suspend fun onTurnError(context: TurnErrorContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_ERROR,
                    sessionId = context.turn.sessionId,
                    runId = context.turn.runId,
                    assistantId = context.turn.assistant.id,
                    error = context.error.message ?: context.error.javaClass.simpleName,
                    data = buildJsonObject { put("aborted", context.aborted) },
                ),
            )
        }

        override suspend fun onTurnSettled(context: TurnSettledContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TURN_SETTLED,
                    sessionId = context.sessionId,
                    runId = context.lastRunId,
                    assistantId = context.assistantId,
                    reason = context.terminalState,
                ),
            )
        }
    }

    private fun buildStepObserver(): AgentHook = object : AgentHook {
        override suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.STEP_BEFORE,
                    data = buildJsonObject {
                        put("step", step)
                        put("messageCount", messages.size)
                    },
                ),
            )
            return PreStepDecision.Allow
        }

        override suspend fun onPostStep(step: Int, messages: List<PromptMessage>): PostStepDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.STEP_AFTER,
                    data = buildJsonObject {
                        put("step", step)
                        put("messageCount", messages.size)
                    },
                ),
            )
            return PostStepDecision.Keep
        }

        override suspend fun onRequest(step: Int, model: String?): RequestDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.REQUEST_BEFORE,
                    data = buildJsonObject {
                        put("step", step)
                        model?.let { put("modelId", it) }
                    },
                ),
            )
            return RequestDecision.Allow
        }

        override suspend fun onRequestAfter(context: RequestAfterContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.REQUEST_AFTER,
                    sessionId = context.sessionId.orEmpty(),
                    runId = context.runId,
                    assistantId = context.assistantId,
                    data = buildJsonObject {
                        put("step", context.step)
                        context.modelId?.let { put("modelId", it) }
                        put("textLength", context.textLength)
                        put("toolCallCount", context.toolCallCount)
                        put("promptTokens", context.promptTokens)
                        put("completionTokens", context.completionTokens)
                        put("totalTokens", context.totalTokens)
                        put("durationMs", context.durationMs)
                    },
                ),
            )
        }

        override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.REQUEST_ERROR,
                    sessionId = context.sessionId.orEmpty(),
                    runId = context.runId,
                    assistantId = context.assistantId,
                    error = context.error.message ?: context.error.javaClass.simpleName,
                    data = buildJsonObject {
                        put("step", context.step)
                        put("attempt", context.attempt)
                        context.modelId?.let { put("modelId", it) }
                    },
                ),
            )
            return RequestErrorDecision.Propagate
        }

        override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TOOL_BEFORE,
                    sessionId = call.sessionId,
                    data = buildJsonObject {
                        put("name", call.name)
                        call.callId?.let { put("callId", it) }
                    },
                ),
            )
            return null
        }

        override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TOOL_AFTER,
                    sessionId = call.sessionId,
                    data = buildJsonObject {
                        put("name", call.name)
                        call.callId?.let { put("callId", it) }
                        put("isError", result.isError)
                        put("resultLength", result.text.length)
                    },
                ),
            )
            return null
        }

        override suspend fun onToolPostFailure(call: ToolCallContext, result: ToolResultContent): List<String> {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.TOOL_ERROR,
                    sessionId = call.sessionId,
                    error = result.text.take(512),
                    data = buildJsonObject {
                        put("name", call.name)
                        call.callId?.let { put("callId", it) }
                    },
                ),
            )
            return emptyList()
        }

        override suspend fun onBeforeCompact(step: Int, messageCount: Int): CompactBeforeDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.COMPACT_BEFORE,
                    data = buildJsonObject {
                        put("step", step)
                        put("messageCount", messageCount)
                    },
                ),
            )
            return CompactBeforeDecision.Allow
        }

        override suspend fun onCompactError(context: CompactErrorContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.COMPACT_ERROR,
                    sessionId = context.sessionId.orEmpty(),
                    runId = context.runId,
                    assistantId = context.assistantId,
                    error = context.error,
                    data = buildJsonObject {
                        put("step", context.step)
                        put("messageCount", context.messageCount)
                    },
                ),
            )
        }
    }

    private fun buildSubagentObserver(): SubagentLifecycleHook = object : SubagentLifecycleHook {
        override val id: String = SUBAGENT_OBSERVER_ID
        override val priority: Int = OBSERVER_PRIORITY

        override suspend fun onSubagentStart(context: SubagentStartContext): SubagentStartDecision {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.SUBAGENT_START,
                    sessionId = context.sessionId,
                    assistantId = context.assistantId,
                    data = buildJsonObject {
                        context.parentSessionId?.let { put("parentSessionId", it) }
                        put("title", context.title)
                        put("modelId", context.modelId)
                        put("source", context.source.name)
                    },
                ),
            )
            return SubagentStartDecision.Allow
        }

        override suspend fun onSubagentEnd(context: SubagentEndContext) {
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = PluginSignalEvents.SUBAGENT_END,
                    sessionId = context.sessionId,
                    assistantId = context.assistantId,
                    reason = context.status,
                    error = context.error,
                    data = buildJsonObject {
                        context.parentSessionId?.let { put("parentSessionId", it) }
                        put("title", context.title)
                        put("durationMs", context.durationMs)
                    },
                ),
            )
        }
    }

    private fun buildSessionObserver(): SessionLifecycleHook = object : SessionLifecycleHook {
        override val id: String = SESSION_OBSERVER_ID
        override val priority: Int = OBSERVER_PRIORITY

        override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> {
            val eventType = when (input.source) {
                SessionLifecycleSource.STARTUP -> PluginSignalEvents.SESSION_STARTUP
                SessionLifecycleSource.RESUME -> PluginSignalEvents.SESSION_RESUME
                SessionLifecycleSource.COMPACT -> PluginSignalEvents.SESSION_COMPACT
                SessionLifecycleSource.DELETE -> PluginSignalEvents.SESSION_DELETED
            }
            daemon.emitSignal(
                PluginRuntimeEvent(
                    type = eventType,
                    sessionId = input.sessionId,
                    assistantId = input.assistantId,
                    data = buildJsonObject { put("source", input.source.name) },
                ),
            )
            if (input.source == SessionLifecycleSource.COMPACT) {
                daemon.emitSignal(
                    PluginRuntimeEvent(
                        type = PluginSignalEvents.COMPACT_DONE,
                        sessionId = input.sessionId,
                        assistantId = input.assistantId,
                    ),
                )
            }
            return emptyList()
        }
    }

    companion object {
        private const val OBSERVER_PRIORITY = Int.MAX_VALUE - 1
        private const val TURN_OBSERVER_ID = "builtin.unified_signal.turn"
        private const val STEP_OBSERVER_ID = "builtin.unified_signal.step"
        private const val SUBAGENT_OBSERVER_ID = "builtin.unified_signal.subagent"
        private const val SESSION_OBSERVER_ID = "builtin.unified_signal.session"
    }
}
