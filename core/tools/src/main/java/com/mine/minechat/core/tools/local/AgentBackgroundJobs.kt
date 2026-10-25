package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessagePart
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 子代理后台运行器（**方案 A 2026-10-25**）：agent_run / agent_send 的唯一执行体。
 *
 * 与旧实现（TaskAgentRunner + 独立 SYSTEM_PROMPT + 自己拼 seed）的区别：
 *  - 生成 = [com.mine.minechat.core.domain.session.SessionTurnService]（主聊天同一条
 *    `ChatGenerationRunner` / `PromptBuilder` / `SessionConfig` / 工具回环），不再有第二套管线；
 *  - 任务 user 消息 / assistant 终稿都由该服务按普通会话落库，本类只管准入、活跃计数、事件；
 *  - 终局三分支（完成 / 停止 / 失败）都回父会话（停止也回，不再静默）。
 *
 * 每父会话活跃上限 5（对齐 DSH）；**唯一实例**住 [AgentToolDeps.backgroundJobs]。
 */
internal class AgentBackgroundJobs(internal val deps: AgentToolDeps) {

    /** 启动结果：容量满 / 建会话失败 / 生成服务拒收必须可区分，不能都译成「已达上限」。 */
    internal sealed interface StartOutcome {
        data class Started(val jobId: String) : StartOutcome
        data object AtCapacity : StartOutcome
        data class Failed(val reason: String) : StartOutcome
    }

    private val active = ConcurrentHashMap<String, AtomicInteger>()

    /** 启动后台子代理：返回 jobId（= 子会话 id）或可读失败原因。 */
    suspend fun start(
        task: String,
        description: String?,
        sessionId: String,
        assistantId: String,
        modelId: String?,
        originMessageId: String?,
    ): StartOutcome {
        if (!acquire(sessionId)) return StartOutcome.AtCapacity
        val childId = "sub-" + UUID.randomUUID().toString().take(8)
        val store = SubagentRunStore(deps.sessions, deps.assistants)
        try {
            store.openChild(childId, sessionId, assistantId, modelId, description, task, originMessageId)
        } catch (e: Throwable) {
            release(sessionId)
            deps.events?.emit(
                AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 会话创建失败：${reason(e)}"),
            )
            return StartOutcome.Failed("会话创建失败：${reason(e)}")
        }
        deps.live?.markRunning(childId)
        val accepted = deps.turns?.start(
            SessionTurnRequest(
                sessionId = childId,
                input = listOf(ChatMessagePart.Text(task)),
                modelId = modelId,
                onDelta = { parts -> deps.live?.pushSteps(childId, parts) },
                onFinished = {
                    deps.live?.markEnded(childId)
                    release(sessionId)
                },
            ),
        ) ?: false
        if (!accepted) {
            deps.live?.markEnded(childId)
            release(sessionId)
            // 生成服务拒收时子行还没消息，整行撤回；否则会留下一个空的「运行中」子会话。
            runCatching { deps.sessions.delete(childId) }
            deps.events?.emit(
                AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 启动失败（生成服务未装配或已在运行）。"),
            )
            return StartOutcome.Failed("生成服务未装配或子会话已在运行。")
        }
        return StartOutcome.Started(childId)
    }

    /**
     * 续聊投递：占坑即回 true；满额 / 生成服务拒收 = false（调用方转可读错误）。
     * 新 user 消息由 SessionTurnService 落库，本方法不先写（失败不留孤儿任务行）。
     */
    fun continueRun(subagentId: String, parentSessionId: String, message: String): Boolean {
        if (!acquire(parentSessionId)) return false
        deps.live?.markRunning(subagentId)
        val accepted = deps.turns?.start(
            SessionTurnRequest(
                sessionId = subagentId,
                input = listOf(ChatMessagePart.Text(message)),
                onDelta = { parts -> deps.live?.pushSteps(subagentId, parts) },
                onFinished = {
                    deps.live?.markEnded(subagentId)
                    release(parentSessionId)
                },
            ),
        ) ?: false
        if (!accepted) {
            deps.live?.markEnded(subagentId)
            release(parentSessionId)
            return false
        }
        return true
    }

    private fun acquire(sessionId: String): Boolean {
        val counter = active.getOrPut(sessionId) { AtomicInteger(0) }
        if (counter.incrementAndGet() > MAX_ACTIVE_PER_SESSION) {
            counter.decrementAndGet()
            return false
        }
        return true
    }

    private fun release(sessionId: String) {
        active[sessionId]?.decrementAndGet()
    }

    private fun reason(e: Throwable): String = e.message ?: e.javaClass.simpleName

    companion object {
        const val MAX_ACTIVE_PER_SESSION = 5
    }
}