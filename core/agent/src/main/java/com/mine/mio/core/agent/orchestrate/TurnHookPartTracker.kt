package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.runtime.NoopPartsDelta
import com.mine.mio.core.agent.runtime.closeOpenThinking
import com.mine.mio.core.domain.command.SlashCommandTurnHook
import com.mine.mio.core.domain.lifecycle.HookExecutionRecord
import com.mine.mio.core.domain.lifecycle.HookOutcome
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.model.ChatMessagePart

// 将轮次级钩子的真实活动与终态投影为回复气泡内的 ChatMessagePart.Hook 过程日志：
// - 未命中/静默放行的内置钩子零噪声（不建块、不刷帧）；
// - 正在执行时实时写入 running=true 过程块并在原地热更新文案；
// - 完成后原地定格为含触发阶段、状态、耗时与结果摘要的可回看日志块。
internal class TurnHookPartTracker(
    private val parts: MutableList<ChatMessagePart>,
    private val listener: AgentLoopListener,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val auditSink: (HookExecutionRecord) -> Unit,
) {
    private val lock = Any()
    private val activitySink = listener.activityReporter()
    private var activeHookId: String? = null
    private var activePartIndex: Int = -1
    private var capturingAfterTurn: Boolean = false
    private val afterTurnParts = mutableListOf<ChatMessagePart.Hook>()

    fun onActivity(activity: TurnActivity?) {
        activitySink(activity)
        if (activity == null) return
        val snapshot = synchronized(lock) {
            val existingIdx = activePartIndex
            if (activeHookId == activity.hookId && existingIdx in parts.indices && parts[existingIdx] is ChatMessagePart.Hook) {
                val prev = parts[existingIdx] as ChatMessagePart.Hook
                parts[existingIdx] = prev.copy(
                    stage = activity.stage,
                    title = activity.label,
                    status = "running",
                    running = true,
                )
            } else {
                closeOpenThinking(parts)
                parts.add(
                    ChatMessagePart.Hook(
                        hookId = activity.hookId,
                        stage = activity.stage,
                        title = activity.label,
                        status = "running",
                        running = true,
                    ),
                )
                activePartIndex = parts.lastIndex
                activeHookId = activity.hookId
            }
            parts.toList()
        }
        publish(snapshot)
    }

    fun onRecord(record: HookExecutionRecord) {
        auditSink(record)
        if (record.event !in BUBBLE_EVENTS) return
        val snapshot = synchronized(lock) {
            val existingIdx = activePartIndex
            val hasRunning = activeHookId == record.hookId &&
                existingIdx in parts.indices &&
                parts[existingIdx] is ChatMessagePart.Hook
            if (hasRunning) {
                val prev = parts[existingIdx] as ChatMessagePart.Hook
                val settled = prev.copy(
                    stage = record.event,
                    detail = record.detail.orEmpty(),
                    status = record.outcome.toPartStatus(),
                    durationMs = record.durationMs,
                    running = false,
                )
                parts[existingIdx] = settled
                if (capturingAfterTurn) afterTurnParts += settled
                activePartIndex = -1
                activeHookId = null
                parts.toList()
            } else if (shouldMaterializeWithoutActivity(record)) {
                closeOpenThinking(parts)
                val settled = ChatMessagePart.Hook(
                    hookId = record.hookId,
                    stage = record.event,
                    title = friendlyHookTitle(record.hookId, record.event),
                    detail = record.detail.orEmpty(),
                    status = record.outcome.toPartStatus(),
                    durationMs = record.durationMs,
                    running = false,
                )
                parts.add(settled)
                if (capturingAfterTurn) afterTurnParts += settled
                parts.toList()
            } else {
                null
            }
        }
        if (snapshot != null) publish(snapshot)
    }

    fun beginAfterTurn() = synchronized(lock) {
        capturingAfterTurn = true
        afterTurnParts.clear()
    }

    fun drainAfterTurnParts(): List<ChatMessagePart.Hook> = synchronized(lock) {
        capturingAfterTurn = false
        val out = afterTurnParts.toList()
        afterTurnParts.clear()
        out
    }

    fun reset() = synchronized(lock) {
        activeHookId = null
        activePartIndex = -1
        capturingAfterTurn = false
        afterTurnParts.clear()
    }

    private fun publish(snapshot: List<ChatMessagePart>) {
        listener.onPartsSnapshot(snapshot)
        if (onDelta !== NoopPartsDelta) onDelta(snapshot)
    }

    private fun shouldMaterializeWithoutActivity(record: HookExecutionRecord): Boolean {
        if (record.hookId == SlashCommandTurnHook.HOOK_ID) return false
        if (record.outcome == HookOutcome.SKIPPED) return false
        return record.outcome == HookOutcome.BLOCKED ||
            record.outcome == HookOutcome.FAILED ||
            !record.detail.isNullOrBlank()
    }

    private fun HookOutcome.toPartStatus(): String = when (this) {
        HookOutcome.COMPLETED -> "completed"
        HookOutcome.BLOCKED -> "blocked"
        HookOutcome.FAILED -> "failed"
        HookOutcome.SKIPPED -> "completed"
    }

    private fun friendlyHookTitle(hookId: String, event: String): String = when {
        hookId == RoundAutomationTurnHook.HOOK_ID -> "前置自动化"
        hookId.startsWith("plugin.") -> hookId.removePrefix("plugin.")
        hookId.startsWith("workspace.") -> hookId.removePrefix("workspace.")
        else -> hookId.ifBlank { event }
    }

    companion object {
        private val BUBBLE_EVENTS = setOf("turn/before", "turn/stopping", "turn/after")
    }
}
