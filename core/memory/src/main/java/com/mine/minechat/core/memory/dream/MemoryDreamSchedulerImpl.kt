package com.mine.minechat.core.memory.dream

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.dream.MemoryDreamScheduler
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.model.MemoryDreamRun
import com.mine.minechat.core.model.MemoryDreamStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [MemoryDreamScheduler] 实现（方案 D5）：五触发 + 闲置定时器 + failed 标记。
 *
 * - 失败不自动重试：scope 进 failed 集，**新轮完成（= 新内容）或手动**才清标记再触发。
 * - 闲置定时器单槽：最新完成事件的会话重置计时（一次只有一个「刚聊完」的会话）。
 * - 触发即排程（协程内跑），域级互斥由 Consolidator 的 scopeLock 保证；
 *   running 标记与 failed 判定由本类统一收口（触发面不并发重入）。
 */
internal class MemoryDreamSchedulerImpl(
    private val consolidator: MemoryDreamConsolidator,
    private val selection: ChatSelection,
    private val messageRepo: MessageRepository,
    private val progressDao: MemoryProgressDao,
    private val sessionRepo: SessionRepository,
) : MemoryDreamScheduler {

    companion object {
        /** 整理闲置延迟（方案 §3.10）。 */
        const val IDLE_DELAY_MS = 2L * 60 * 1000

        /** 积压轮数即触发。 */
        const val PENDING_TURN_TRIGGER = 6

        private const val TAG = "MemoryDream"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow<Map<String, MemoryDreamStatus>>(emptyMap())
    private val failedScopes = mutableSetOf<String>()
    private val triggerLock = Mutex()
    private var idleTimer: Job? = null

    // ---- 触发面 ----

    override fun onTurnFinished(sessionId: String) {
        // 新轮完成 = 新内容：清 failed 标记（失败域可再触发，方案 D5）
        synchronized(failedScopes) { failedScopes.remove(sessionKey(sessionId)) }
        scope.launch {
            val pending = pendingTurnsOf(sessionId)
            updateState(sessionKey(sessionId)) { it.copy(pendingTurns = pending) }
            if (pending >= PENDING_TURN_TRIGGER) {
                triggerSession(sessionId, reason = "积压 $pending 轮")
            } else {
                restartIdleTimer(sessionId)
            }
        }
    }

    override fun onConversationLeft(sessionId: String) {
        scope.launch {
            val pending = pendingTurnsOf(sessionId)
            if (pending > 0) triggerSession(sessionId, reason = "离开会话（$pending 轮待整理）")
        }
    }

    override fun onAppHidden() {
        scope.launch {
            // 当前会话 SESSION 域 + GLOBAL 域各跑一遍（GLOBAL 覆盖其余勾组会话）
            selection.selectedSessionId.value?.let { sessionId ->
                if (pendingTurnsOf(sessionId) > 0) triggerSession(sessionId, reason = "切后台")
            }
            triggerGlobal(fullReview = false, reason = "切后台")
        }
    }

    override suspend fun resumePending() {
        // 启动补漏：同步走完（BootstrapService 冷启调用，返回即本轮补漏已排完）
        selection.selectedSessionId.value?.let { sessionId ->
            if (pendingTurnsOf(sessionId) > 0) triggerSession(sessionId, reason = "启动补漏")
        }
        triggerGlobal(fullReview = false, reason = "启动补漏")
    }

    override fun organize(scopeToRun: MemoryScope) {
        scope.launch {
            when (scopeToRun.type) {
                MemoryScopeType.GLOBAL -> triggerGlobal(fullReview = true, reason = "手动全库整理", force = true)
                MemoryScopeType.ASSISTANT ->
                    triggerAssistant(scopeToRun.id, reason = "手动整理角色记忆", force = true)
                else -> triggerSession(scopeToRun.id, reason = "手动整理", force = true)
            }
        }
    }

    override fun statusFlow(scopeWanted: MemoryScope): Flow<MemoryDreamStatus> {
        val key = scopeKey(scopeWanted)
        return state.map { map -> map[key] ?: MemoryDreamStatus() }
    }

    // ---- 内部 ----

    private fun scopeKey(scope: MemoryScope): String = when (scope.type) {
        MemoryScopeType.GLOBAL -> "GLOBAL"
        MemoryScopeType.ASSISTANT -> "ASSISTANT:${scope.id}"
        else -> "SESSION:${scope.id}"
    }

    private fun sessionKey(sessionId: String): String = "SESSION:$sessionId"

    private suspend fun pendingTurnsOf(sessionId: String): Int = runCatching {
        val timeline = messageRepo.getTimeline(sessionId)
        val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
        countPendingTurns(computePendingMessages(timeline.messages, consolidated))
    }.getOrDefault(0)

    private fun restartIdleTimer(sessionId: String) {
        idleTimer?.cancel()
        idleTimer = scope.launch {
            delay(IDLE_DELAY_MS)
            if (pendingTurnsOf(sessionId) > 0) triggerSession(sessionId, reason = "闲置 ${IDLE_DELAY_MS / 1000} 秒")
        }
    }

    private suspend fun triggerSession(sessionId: String, reason: String, force: Boolean = false) {
        val key = sessionKey(sessionId)
        if (!force && synchronized(failedScopes) { key in failedScopes }) return
        triggerLock.withLock {
            if (state.value[key]?.running == true) return
            updateState(key) { it.copy(running = true) }
        }
        val run = runCatching { consolidator.consolidateSession(sessionId) }
            .getOrElse { t ->
                MemoryDreamRun(
                    scope = MemoryScope.session(sessionId),
                    finishedAt = System.currentTimeMillis(),
                    fullReview = false,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        if (run.error != null) MineLog.w(TAG, "SESSION 整理失败（$reason）：${run.error}")
        synchronized(failedScopes) {
            if (run.error != null) failedScopes += key else failedScopes.remove(key)
        }
        val pendingAfter = pendingTurnsOf(sessionId)
        updateState(key) { it.copy(running = false, lastRun = run, pendingTurns = pendingAfter) }
        // M2-3：SESSION 整理成功后同乘 ASSISTANT 域（同一轮聊天既出卡又沉淀角色记忆；失败互不拖累）
        if (run.error == null) {
            val assistantId = sessionAssistantIdOf(sessionId)
            if (assistantId != null) triggerAssistant(assistantId, reason = reason)
        }
    }

    private suspend fun triggerAssistant(assistantId: String, reason: String, force: Boolean = false) {
        val key = "ASSISTANT:$assistantId"
        if (!force && synchronized(failedScopes) { key in failedScopes }) return
        triggerLock.withLock {
            if (state.value[key]?.running == true) return
            updateState(key) { it.copy(running = true) }
        }
        val run = runCatching { consolidator.consolidateAssistant(assistantId) }
            .getOrElse { t ->
                MemoryDreamRun(
                    scope = MemoryScope.assistant(assistantId),
                    finishedAt = System.currentTimeMillis(),
                    fullReview = false,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        if (run.error != null) MineLog.w(TAG, "ASSISTANT 整理失败（$reason）：${run.error}")
        synchronized(failedScopes) {
            if (run.error != null) failedScopes += key else failedScopes.remove(key)
        }
        updateState(key) { it.copy(running = false, lastRun = run) }
    }

    private suspend fun sessionAssistantIdOf(sessionId: String): String? =
        sessionRepo.getById(sessionId)?.assistantId?.ifBlank { null }

    private suspend fun triggerGlobal(fullReview: Boolean, reason: String, force: Boolean = false) {
        val key = "GLOBAL"
        if (!force && synchronized(failedScopes) { key in failedScopes }) return
        triggerLock.withLock {
            if (state.value[key]?.running == true) return
            updateState(key) { it.copy(running = true) }
        }
        val run = runCatching { consolidator.consolidateGlobal(fullReview) }
            .getOrElse { t ->
                MemoryDreamRun(
                    scope = MemoryScope.global(),
                    finishedAt = System.currentTimeMillis(),
                    fullReview = fullReview,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        if (run.error != null) MineLog.w(TAG, "GLOBAL 整理失败（$reason）：${run.error}")
        synchronized(failedScopes) {
            if (run.error != null) failedScopes += key else failedScopes.remove(key)
        }
        updateState(key) { it.copy(running = false, lastRun = run) }
    }

    private fun updateState(key: String, transform: (MemoryDreamStatus) -> MemoryDreamStatus) {
        while (true) {
            val current = state.value
            val next = current.toMutableMap().apply {
                val status = getOrElse(key) { MemoryDreamStatus() }
                put(key, transform(status))
            }
            if (state.compareAndSet(current, next)) return
        }
    }
}
