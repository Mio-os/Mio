package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveMemoryOwner
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.memory.store.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

// MemoryConsolidationScheduler 实现（2026-11-09 v2 瘦身：纯存储 + 执行体）。
// 判据整体退役——闲置计时 / 6 轮阈值 / failed 标记 / 三级闸门全删（什么时候跑 = 自动化任务上的
// 触发器）；本类只剩：跑一次沉淀（会话路/助手批量/全域路）+ pendingTurns 数据源 + TTL 扫除 + 观测面。
// 同 scope 互斥保留（进行中 = 新触发跳过：checkLock 只守 running 检查，重活在 consolidator 自己的
// per-scope 锁里串行）；失败不自动重试（下一次触发自然再评估，同节奏）。
internal class MemoryConsolidationSchedulerImpl(
    private val consolidator: MemoryConsolidator,
    private val messageRepo: MessageRepository,
    private val progressDao: MemoryProgressDao,
    private val runDao: MemoryRunDao,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
) : MemoryConsolidationScheduler, AutomationRoundsCounter {

    companion object {
        // 助手批量上限。
        const val ASSISTANT_MANUAL_BATCH = 8

        // 助手批量并行度：保守取 2，避免多会话并发抬高服务商限速风险。
        const val ASSISTANT_PARALLELISM = 2

        private const val TAG = "MemoryConsolidate"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow<Map<String, MemoryConsolidationStatus>>(emptyMap())
    // 只守「running 检查 + 置位」的轻锁；重活不持锁（consolidator 内部 per-scope 锁串行）
    private val checkLock = Mutex()
    private var batchRunning = false

    // ---- Rounds 评估数据源（纯存储面：时间线消息 ∖ 已沉淀标记）----

    override suspend fun pendingTurns(sessionId: String): Int = runCatching {
        val timeline = messageRepo.getTimeline(sessionId)
        val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
        countPendingTurns(computePendingMessages(timeline.messages, consolidated))
    }.getOrDefault(0)

    // ---- 执行体 ----

    override suspend fun consolidateSession(sessionId: String) = runSession(sessionId, null)
    override suspend fun consolidateSession(sessionId: String, task: AutomationTask) = runSession(sessionId, task)

    private suspend fun runSession(sessionId: String, recipe: AutomationTask?): MemoryConsolidationRun {
        if (MaintenanceGate.isActive()) return skippedOf(sessionId)
        val ownerId = sessionRepo.resolveMemoryOwner(sessionId)?.sessionId
            ?: return skippedOf(sessionId, "找不到这条会话所属的主会话记忆。")
        val key = "SESSION:$ownerId"
        // 同 scope 进行中 = 跳过（不排队——下一次触发自然再评估）
        val entered = checkLock.withLock {
            val running = state.value[key]?.running == true
            if (!running) updateState(key) { it.copy(running = true) }
            !running
        }
        if (!entered) return skippedOf(ownerId, "该会话沉淀进行中。")
        try {
            val run = runCatching { consolidator.consolidateConversation(ownerId, recipe = recipe) }
                .getOrElse { t -> failedRun(MemoryScope.session(ownerId), System.currentTimeMillis(), t.message ?: t.javaClass.simpleName) }
            if (run.error != null) MineLog.w(TAG, "会话沉淀失败：${run.error}")
            if (run.skippedReason == null) recordRun(run)
            updateState(key) { it.copy(running = false, lastRun = run, progress = null) }
            return run
        } finally {
            updateState(key) { it.copy(running = false) }
        }
    }

    override suspend fun consolidateAssistant(assistantId: String) = runAssistant(assistantId, null)
    override suspend fun consolidateAssistant(assistantId: String, task: AutomationTask) = runAssistant(assistantId, task)

    private suspend fun runAssistant(assistantId: String, recipe: AutomationTask?) {
        if (MaintenanceGate.isActive()) return
        // 同助手批量进行中 = 跳过
        val entered = checkLock.withLock {
            if (batchRunning) false else { batchRunning = true; true }
        }
        if (!entered) return
        try {
            organizeAssistant(assistantId, recipe)
        } finally {
            checkLock.withLock { batchRunning = false }
        }
    }

    override suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String) = runGlobal(fullReview, taskModelId, null)
    override suspend fun consolidateGlobal(fullReview: Boolean, task: AutomationTask) = runGlobal(fullReview, task.modelId, task)

    private suspend fun runGlobal(fullReview: Boolean, taskModelId: String, recipe: AutomationTask?): MemoryConsolidationRun {
        if (MaintenanceGate.isActive()) return skippedGlobal(fullReview)
        val key = "GLOBAL"
        val entered = checkLock.withLock {
            val running = state.value[key]?.running == true
            if (!running) updateState(key) { it.copy(running = true) }
            !running
        }
        if (!entered) return skippedGlobal(fullReview, "全局沉淀进行中。")
        try {
            val started = System.currentTimeMillis()
            val run = runCatching { consolidator.consolidateGlobal(fullReview, taskModelId, recipe) }
                .getOrElse { t -> failedRun(MemoryScope.global(), started, t.message ?: t.javaClass.simpleName) }
            if (run.error != null) MineLog.w(TAG, "全局沉淀失败：${run.error}")
            if (run.skippedReason == null) recordRun(run)
            updateState(key) { it.copy(running = false, lastRun = run, progress = null) }
            return run
        } finally {
            updateState(key) { it.copy(running = false) }
        }
    }

    // 手动档（记忆页沉淀钮）：三域直入，不受触发器影响
    override suspend fun organize(scopeToRun: MemoryScope) {
        when (scopeToRun.type) {
            MemoryScopeType.GLOBAL -> consolidateGlobal(fullReview = true)
            MemoryScopeType.ASSISTANT -> consolidateAssistant(scopeToRun.id)
            else -> consolidateSession(scopeToRun.id)
        }
    }

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）+ 过期 run 历史；记忆文件是持久面不受影响。
    override suspend fun sweepDerived(cutoff: Long) {
        if (MaintenanceGate.isActive()) return
        runCatching {
            sessionRepo.sweepDerivedSessions(cutoff)
            runDao.deleteExpiredBefore(cutoff)
        }.onFailure { MineLog.w(TAG, "TTL 清扫失败：${it.message}") }
    }

    override fun statusFlow(scopeWanted: MemoryScope): Flow<MemoryConsolidationStatus> {
        val key = scopeKey(scopeWanted)
        return state.map { map -> map[key] ?: MemoryConsolidationStatus() }
    }

    // ---- 内部 ----

    // 助手批量：该助手的会话并行跑会话路（≤8，并发上限 2）；单点失败不拖批。助手记忆用助手模型。
    private suspend fun organizeAssistant(assistantId: String, recipe: AutomationTask?) {
        val key = "ASSISTANT:$assistantId"
        updateState(key) { it.copy(running = true) }
        val sessions: List<ChatSession> = runCatching {
            sessionRepo.observeByAssistant(assistantId).firstOrNull().orEmpty()
                .sortedByDescending { it.updatedAt }
                .take(ASSISTANT_MANUAL_BATCH)
        }.getOrDefault(emptyList())
        val batchStarted = System.currentTimeMillis()
        // 并行跑：单点失败不拖批——每个会话的失败各自落档（聚合行记首个错）
        val runs: List<MemoryConsolidationRun> = coroutineScope {
            val gate = Semaphore(ASSISTANT_PARALLELISM)
            sessions.map { session ->
                async {
                    gate.withPermit {
                        consolidator.consolidateConversation(session.id, forceAssistantModel = true, recipe = recipe)
                    }
                }
            }.awaitAll()
        }
        // 跳过 run 不进账本（只有真跑过的才记录）
        for (run in runs) {
            if (run.skippedReason == null) recordRun(run)
        }
        // 助手键另落一行聚合（本档一次触发的总账）
        recordRun(aggregateAssistantRun(assistantId, runs, batchStarted))
        updateState(key) { it.copy(running = false, lastRun = runs.lastOrNull(), progress = null) }
    }

    private fun skippedOf(sessionId: String, reason: String = "维护窗口") = MemoryConsolidationRun(
        scope = MemoryScope.session(sessionId),
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        skippedReason = reason,
    )

    private fun skippedGlobal(fullReview: Boolean, reason: String = "维护窗口") = MemoryConsolidationRun(
        scope = MemoryScope.global(),
        finishedAt = System.currentTimeMillis(),
        fullReview = fullReview,
        skippedReason = reason,
    )

    private fun scopeKey(scope: MemoryScope): String = when (scope.type) {
        MemoryScopeType.GLOBAL -> "GLOBAL"
        MemoryScopeType.ASSISTANT -> "ASSISTANT:${scope.id}"
        else -> "SESSION:${scope.id}"
    }

    // 历史落库（run 自己的 scope 键；失败也记；跳过不记）。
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
