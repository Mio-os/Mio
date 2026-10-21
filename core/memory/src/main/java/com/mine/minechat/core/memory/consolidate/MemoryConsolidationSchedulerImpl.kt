package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.memory.store.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * [MemoryConsolidationScheduler] 实现（M3方案 §1 M3-2 两路）：五触发 + 闲置定时器 + failed 标记。
 *
 * - 会话路（原 SESSION+ASSISTANT 同乘链并一）：一个会话一次触发即卡+角色库双产物。
 * - 失败不自动重试：scope 进 failed 集，**新轮完成（= 新内容）或手动**才清标记再触发。
 * - 闲置定时器单槽：最新完成事件的会话重置计时（一次只有一个「刚聊完」的会话）。
 * - 触发即排程（协程内跑），域级互斥由 Consolidator 的 scopeLock 保证；
 *   running 标记与 failed 判定由本类统一收口（触发面不并发重入）。
 */
internal class MemoryConsolidationSchedulerImpl(
    private val consolidator: MemoryConsolidator,
    private val selection: ChatSelection,
    private val messageRepo: MessageRepository,
    private val progressDao: MemoryProgressDao,
    private val runDao: MemoryRunDao,
    private val sessionRepo: SessionRepository,
) : MemoryConsolidationScheduler {

    companion object {
        /** 沉淀闲置延迟（方案 §3.10）。 */
        const val IDLE_DELAY_MS = 2L * 60 * 1000

        /** 积压轮数即触发。 */
        const val PENDING_TURN_TRIGGER = 6

        /** 助手手动档批量上限（对齐全局路 ≤8 会话/批口径）。 */
        const val ASSISTANT_MANUAL_BATCH = 8

        /**
         * 助手手动档并行度（T5 单裁）：2 = 保守——沉淀每次最多 32 步模型调用，
         * 多个会话并发会显著抬高服务商限速风险；各会话 run 互不阻塞（单点失败不拖批）。
         */
        const val ASSISTANT_PARALLELISM = 2

        private const val TAG = "MemoryConsolidate"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow<Map<String, MemoryConsolidationStatus>>(emptyMap())
    private val failedScopes = mutableSetOf<String>()
    private val triggerLock = Mutex()
    private var idleTimer: Job? = null

    // ---- 触发面 ----

    override fun onTurnFinished(sessionId: String) {
        if (MaintenanceGate.isActive()) return
        // 新轮完成 = 新内容：清 failed 标记（失败域可再触发，方案 D5）
        synchronized(failedScopes) { failedScopes.remove(sessionKey(sessionId)) }
        scope.launch {
            val pending = pendingTurnsOf(sessionId)
            updateState(sessionKey(sessionId)) { it.copy(pendingTurns = pending) }
            if (pending >= PENDING_TURN_TRIGGER) {
                triggerConversation(sessionId, reason = "积压 $pending 轮")
            } else {
                restartIdleTimer(sessionId)
            }
        }
    }

    override fun onConversationLeft(sessionId: String) {
        if (MaintenanceGate.isActive()) return
        scope.launch {
            val pending = pendingTurnsOf(sessionId)
            if (pending > 0) triggerConversation(sessionId, reason = "离开会话（$pending 轮待沉淀）")
        }
    }

    /** 第⑥触发器（P4-T7）：压缩把老历史折进摘要行后，若有待整理内容立即跑一轮（不等闲置计时）。 */
    override fun onContextCompacted(sessionId: String) {
        if (MaintenanceGate.isActive()) return
        scope.launch {
            if (pendingTurnsOf(sessionId) > 0) triggerConversation(sessionId, reason = "上下文压缩后")
        }
    }

    override fun onAppHidden() {
        if (MaintenanceGate.isActive()) return
        scope.launch {
            // 当前会话会话路 + 全局路各跑一遍（全局路覆盖其余勾组会话）
            selection.selectedSessionId.value?.let { sessionId ->
                if (pendingTurnsOf(sessionId) > 0) triggerConversation(sessionId, reason = "切后台")
            }
            triggerGlobal(fullReview = false, reason = "切后台")
        }
    }

    override suspend fun resumePending() {
        if (MaintenanceGate.isActive()) return
        // 启动补漏：同步走完（BootstrapService 冷启调用，返回即本轮补漏已排完）
        selection.selectedSessionId.value?.let { sessionId ->
            if (pendingTurnsOf(sessionId) > 0) triggerConversation(sessionId, reason = "启动补漏")
        }
        triggerGlobal(fullReview = false, reason = "启动补漏")
    }

    override fun organize(scopeToRun: MemoryScope) {
        if (MaintenanceGate.isActive()) return
        scope.launch {
            when (scopeToRun.type) {
                MemoryScopeType.GLOBAL -> triggerGlobal(fullReview = true, reason = "手动全库沉淀", force = true)
                MemoryScopeType.ASSISTANT -> organizeAssistant(scopeToRun.id)
                else -> triggerConversation(scopeToRun.id, reason = "手动沉淀", force = true)
            }
        }
    }

    override fun statusFlow(scopeWanted: MemoryScope): Flow<MemoryConsolidationStatus> {
        val key = scopeKey(scopeWanted)
        return state.map { map -> map[key] ?: MemoryConsolidationStatus() }
    }

    // ---- 内部 ----

    /** 助手手动档（M3-4 助手记忆页动作）：该助手的会话**并行**跑会话路（≤8，并发上限 [ASSISTANT_PARALLELISM]）；单点失败不拖批。 */
    private suspend fun organizeAssistant(assistantId: String) {
        val key = "ASSISTANT:$assistantId"
        if (state.value[key]?.running == true) return
        updateState(key) { it.copy(running = true) }
        val sessions = runCatching {
            sessionRepo.observeByAssistant(assistantId).firstOrNull().orEmpty()
                .sortedByDescending { it.updatedAt }
                .take(ASSISTANT_MANUAL_BATCH)
        }.getOrDefault(emptyList())
        val batchStarted = System.currentTimeMillis()
        // 并行跑（T5）：单点失败不拖批——每个会话的失败各自落档（聚合行记首个错），去「失败即止」
        val runs = coroutineScope {
            val gate = Semaphore(ASSISTANT_PARALLELISM)
            sessions.map { session ->
                async {
                    gate.withPermit {
                        consolidator.consolidateConversation(session.id) { line ->
                            updateState(key) { it.copy(progress = line) } // D13：批量档进度挂 ASSISTANT 键
                        }
                    }
                }
            }.awaitAll()
        }
        runs.forEach { recordRun(it) } // 每个会话 run 落各自 SESSION 键（会话页弹窗看本会话的）
        // 助手键另落一行聚合（本档一次触发的总账：改删并集 / 首个错 / 墙钟耗时 / usage 求和）
        val aggregate = MemoryConsolidationRun(
            scope = MemoryScope.assistant(assistantId),
            finishedAt = System.currentTimeMillis(),
            fullReview = false,
            changedFiles = runs.flatMap { it.changedFiles }.distinct(),
            deletedFiles = runs.flatMap { it.deletedFiles }.distinct(),
            durationMs = System.currentTimeMillis() - batchStarted,
            error = runs.firstOrNull { it.error != null }?.error,
            usage = runs.mapNotNull { it.usage }.takeIf { it.isNotEmpty() }?.let { usages ->
                TokenUsage(
                    promptTokens = usages.sumOf { it.promptTokens },
                    cachedTokens = usages.sumOf { it.cachedTokens },
                    completionTokens = usages.sumOf { it.completionTokens },
                )
            },
        )
        recordRun(aggregate)
        updateState(key) { it.copy(running = false, lastRun = runs.lastOrNull(), progress = null) }
    }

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
            if (pendingTurnsOf(sessionId) > 0) triggerConversation(sessionId, reason = "闲置 ${IDLE_DELAY_MS / 1000} 秒")
        }
    }

    private suspend fun triggerConversation(sessionId: String, reason: String, force: Boolean = false) {
        if (MaintenanceGate.isActive()) return
        val key = sessionKey(sessionId)
        if (!force && synchronized(failedScopes) { key in failedScopes }) return
        triggerLock.withLock {
            if (state.value[key]?.running == true) return
            updateState(key) { it.copy(running = true) }
        }
        val run = runCatching {
            consolidator.consolidateConversation(sessionId) { line ->
                updateState(key) { it.copy(progress = line) } // D13 过程可见态：运行中实时走字
            }
        }.getOrElse { t ->
                MemoryConsolidationRun(
                    scope = MemoryScope.session(sessionId),
                    finishedAt = System.currentTimeMillis(),
                    fullReview = false,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        if (run.error != null) MineLog.w(TAG, "会话沉淀失败（$reason）：${run.error}")
        synchronized(failedScopes) {
            if (run.error != null) failedScopes += key else failedScopes.remove(key)
        }
        recordRun(run)
        val pendingAfter = pendingTurnsOf(sessionId)
        updateState(key) { it.copy(running = false, lastRun = run, pendingTurns = pendingAfter, progress = null) }
    }

    private suspend fun triggerGlobal(fullReview: Boolean, reason: String, force: Boolean = false) {
        if (MaintenanceGate.isActive()) return
        val key = "GLOBAL"
        if (!force && synchronized(failedScopes) { key in failedScopes }) return
        triggerLock.withLock {
            if (state.value[key]?.running == true) return
            updateState(key) { it.copy(running = true) }
        }
        val run = runCatching {
            consolidator.consolidateGlobal(fullReview) { line ->
                updateState(key) { it.copy(progress = line) } // D13 过程可见态：运行中实时走字
            }
        }.getOrElse { t ->
                MemoryConsolidationRun(
                    scope = MemoryScope.global(),
                    finishedAt = System.currentTimeMillis(),
                    fullReview = fullReview,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        if (run.error != null) MineLog.w(TAG, "全局沉淀失败（$reason）：${run.error}")
        synchronized(failedScopes) {
            if (run.error != null) failedScopes += key else failedScopes.remove(key)
        }
        recordRun(run)
        updateState(key) { it.copy(running = false, lastRun = run, progress = null) }
    }

    /** 历史落库（run 自己的 scope 键；失败也记——失败原因同样是历史）。 */
    private suspend fun recordRun(run: MemoryConsolidationRun) {
        runCatching { runDao.insert(run.toEntity()) }
            .onFailure { MineLog.w(TAG, "run history insert failed: ${it.message}") }
    }

    private fun updateState(key: String, transform: (MemoryConsolidationStatus) -> MemoryConsolidationStatus) {
        while (true) {
            val current = state.value
            val next = current.toMutableMap().apply {
                val status = getOrElse(key) { MemoryConsolidationStatus() }
                put(key, transform(status))
            }
            if (state.compareAndSet(current, next)) return
        }
    }
}
