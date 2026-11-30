package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.SubagentWorktreeHandle
import com.mine.mio.core.model.ChatMessagePart
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 子代理后台运行器：agent_run 的唯一执行体；生成委托 SessionTurnService（主聊天同一条管线）。
// 本类只管准入、活跃计数、事件；终局三分支（完成/停止/失败）都回父会话。每父会话活跃上限 5。
internal class AgentBackgroundJobs(internal val deps: AgentToolDeps) {

    // 启动结果：容量满 / 建会话失败 / 生成服务拒收必须可区分。
    internal sealed interface StartOutcome {
        data class Started(
            val jobId: String,
            val executionId: String,
            val worktreeBranch: String? = null,
            val worktreePath: String? = null,
        ) : StartOutcome
        data object AtCapacity : StartOutcome
        data class Failed(val reason: String) : StartOutcome
    }

    private val active = ConcurrentHashMap<String, AtomicInteger>()

    // 启动后台子代理：返回 jobId（= 子会话 id）或可读失败原因。
    // forkSourceSessionId + forkMessageIds 非空 = 真 fork：开子后先把父会话窗口按消息树结构拷进来。
    suspend fun start(
        parentContext: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
        parentConfig: com.mine.mio.core.model.SessionConfig? = null,
        task: String,
        title: String?,
        sessionId: String,
        assistantId: String,
        modelId: String?,
        originMessageId: String?,
        forkSourceSessionId: String? = null,
        forkMessageIds: List<String> = emptyList(),
        requireResult: Boolean = false,
        isolation: String = "none",
        cascadeStopWithParent: Boolean = true,
        allowedToolNames: Set<String>? = null,
        maxPermissionMode: com.mine.mio.core.model.SessionPermission? = null,
        maxSteps: Int? = null,
        rolePromptOverride: String? = null,
    ): StartOutcome {
        if (!acquire(sessionId)) return StartOutcome.AtCapacity
        val childId = UUID.randomUUID().toString()
        val worktreeHandle: SubagentWorktreeHandle? = if (isolation == "worktree") {
            val port = deps.worktrees
            if (port == null) {
                release(sessionId)
                return StartOutcome.Failed("当前环境未启用 git worktree 隔离支持。")
            }
            val baseConfig = parentConfig ?: run {
                val parent = deps.sessions.getById(sessionId)
                val assistant = deps.assistants.getById(assistantId)
                if (parent != null && assistant != null) AgentConfigResolver.forSession(parent, assistant) else null
            }
            val created = port.create(
                workenvId = baseConfig?.workenvId.orEmpty(),
                baseCwd = baseConfig?.workspaceCwd.orEmpty(),
                agentId = childId,
            )
            created.getOrElse { err ->
                release(sessionId)
                return StartOutcome.Failed(reason(err))
            }
        } else {
            null
        }
        val effectiveParentConfig = if (worktreeHandle != null) {
            val base = parentConfig ?: run {
                val parent = deps.sessions.getById(sessionId)
                val assistant = deps.assistants.getById(assistantId)
                if (parent != null && assistant != null) AgentConfigResolver.forSession(parent, assistant) else null
            }
            base?.copy(workspaceCwd = worktreeHandle.workspaceCwd)
        } else {
            parentConfig
        }
        val store = SubagentRunStore(deps.sessions, deps.assistants)
        try {
            store.openChild(childId, sessionId, assistantId, modelId, title, task, originMessageId, effectiveParentConfig)
        } catch (e: Throwable) {
            release(sessionId)
            worktreeHandle?.let { runSuspendCatching { deps.worktrees?.forceCleanup(it) } }
            deps.events?.submit(
                AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 会话创建失败：${reason(e)}", context = parentContext.continuation()),
            )
            return StartOutcome.Failed("会话创建失败：${reason(e)}")
        }
        // 真 fork：父会话窗口拷进子会话（失败 = 整单拒收可读报错，不留缺背景的半吊子子代理）
        if (forkMessageIds.isNotEmpty()) {
            val sourceId = forkSourceSessionId
            val forkRepo = deps.forks
            if (sourceId.isNullOrBlank() || forkRepo == null) {
                release(sessionId)
                worktreeHandle?.let { runSuspendCatching { deps.worktrees?.forceCleanup(it) } }
                runSuspendCatching { deps.sessions.delete(childId) }
                return StartOutcome.Failed("fork 服务未装配，无法携带父会话背景。")
            }
            val forked = runSuspendCatching { forkRepo.forkWindow(sourceId, childId, forkMessageIds) }
            if (forked.isFailure) {
                val why = forked.exceptionOrNull()?.let { reason(it) } ?: "未知原因"
                release(sessionId)
                worktreeHandle?.let { runSuspendCatching { deps.worktrees?.forceCleanup(it) } }
                runSuspendCatching { deps.sessions.delete(childId) }
                deps.events?.submit(
                    AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 携带父会话背景失败：$why", context = parentContext.continuation()),
                )
                return StartOutcome.Failed("携带父会话背景失败：$why")
            }
        }
        val executionId = deps.turns?.startExecution(
            SessionTurnRequest(
                sessionId = childId,
                context = parentContext.continuation().copy(authority = parentContext.authority?.delegate(), overrideConfig = null),
                parentContinuation = parentContext.continuation(),
                requiredParentSessionId = sessionId.takeIf { requireResult },
                parentSessionId = sessionId,
                cascadeStopWithParent = if (requireResult) true else cascadeStopWithParent,
                allowedToolNames = allowedToolNames,
                maxPermissionMode = maxPermissionMode,
                maxSteps = maxSteps,
                rolePromptOverride = rolePromptOverride,
                input = listOf(ChatMessagePart.Text(task)),
                modelId = modelId,
                onDelta = { parts -> deps.live?.pushSteps(childId, parts) },
                onFinished = {
                    deps.live?.clear(childId)
                    worktreeHandle?.let { handle ->
                        runSuspendCatching { withContext(Dispatchers.IO) { deps.worktrees?.finish(handle) } }
                    }
                    release(sessionId)
                },
            ),
        )
        if (executionId == null) {
            deps.live?.clear(childId)
            release(sessionId)
            worktreeHandle?.let { runSuspendCatching { deps.worktrees?.forceCleanup(it) } }
            // 生成服务拒收时子行还没消息，整行撤回，不留空的「运行中」子会话
            runSuspendCatching { deps.sessions.delete(childId) }
            deps.events?.submit(
                AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 启动失败（生成服务未装配或已在运行）。", context = parentContext.continuation()),
            )
            return StartOutcome.Failed("生成服务未装配或子会话已在运行。")
        }
        return StartOutcome.Started(
            jobId = childId,
            executionId = executionId,
            worktreeBranch = worktreeHandle?.branchName,
            worktreePath = worktreeHandle?.workspaceCwd,
        )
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
