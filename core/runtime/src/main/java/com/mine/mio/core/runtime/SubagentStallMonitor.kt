package com.mine.mio.core.runtime

import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// 后台子代理无进展停滞提醒报告（非终态、不改写子代理状态）。
data class SubagentStallReport(
    val agentId: String,
    val parentSessionId: String,
    val title: String,
    val stalledMs: Long,
    val activeTool: String?,
    val activeToolElapsedMs: Long?,
    val reportIndex: Int,
) {
    fun formatText(): String {
        val label = title.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
        val minutes = (stalledMs / 60_000L).coerceAtLeast(1L)
        val toolNote = activeTool?.let { tool ->
            val toolMins = ((activeToolElapsedMs ?: stalledMs) / 60_000L).coerceAtLeast(1L)
            "，当前在途工具：$tool（已耗时约 ${toolMins} 分钟）"
        }.orEmpty()
        return "⏳ 后台子代理 $agentId$label 已连续约 $minutes 分钟无新进展$toolNote。它仍在运行中，可使用 agent_send 纠偏或 agent_interrupt 停止。"
    }
}

// 后台子代理无进展停滞监控：15m → 30m → 60m → 120m（上限 4h）指数退避；
// 等用户审批期间暂停计时；出队前二次复核仍运行且未产生新进展，杜绝过时提醒。
class SubagentStallMonitor(
    private val initialThresholdMs: Long = DEFAULT_INITIAL_THRESHOLD_MS,
    private val maxThresholdMs: Long = DEFAULT_MAX_THRESHOLD_MS,
    private val checkIntervalMs: Long = DEFAULT_CHECK_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isStillRunning: (agentId: String) -> Boolean = { true },
    private val isAwaitingApproval: suspend (agentId: String, parentSessionId: String) -> Boolean = { _, _ -> false },
    private val onStallReport: suspend (SubagentStallReport) -> Unit = {},
) {
    private data class Entry(
        val agentId: String,
        val parentSessionId: String,
        val title: String,
        var lastProgressAt: Long,
        var activeTool: String? = null,
        var activeToolStartedAt: Long? = null,
        var pauseStartedAt: Long? = null,
        var pausedAccumulatedMs: Long = 0L,
        var notifiedCount: Int = 0,
        var currentIntervalMs: Long,
        var nextReportAtElapsedMs: Long,
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val lock = Any()
    @Volatile
    private var monitorJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            while (isActive) {
                delay(checkIntervalMs)
                try {
                    checkOnce()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "停滞监控巡检失败", e)
                }
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun register(agentId: String, parentSessionId: String, title: String) = synchronized(lock) {
        val now = clock()
        entries[agentId] = Entry(
            agentId = agentId,
            parentSessionId = parentSessionId,
            title = title,
            lastProgressAt = now,
            currentIntervalMs = initialThresholdMs,
            nextReportAtElapsedMs = initialThresholdMs,
        )
    }

    fun recordProgress(agentId: String, activeTool: String? = null) {
        synchronized(lock) {
            val entry = entries[agentId] ?: return
            val now = clock()
            entry.lastProgressAt = now
            entry.pausedAccumulatedMs = 0L
            entry.pauseStartedAt = null
            entry.notifiedCount = 0
            entry.currentIntervalMs = initialThresholdMs
            entry.nextReportAtElapsedMs = initialThresholdMs
            if (activeTool != null) {
                if (entry.activeTool != activeTool) {
                    entry.activeTool = activeTool
                    entry.activeToolStartedAt = now
                }
            } else {
                entry.activeTool = null
                entry.activeToolStartedAt = null
            }
        }
    }

    fun setAwaitingApproval(agentId: String, waiting: Boolean) {
        synchronized(lock) {
            val entry = entries[agentId] ?: return
            syncApprovalLocked(entry, waiting, clock())
        }
    }

    fun unregister(agentId: String) {
        synchronized(lock) { entries.remove(agentId) }
    }

    // 单轮巡检（供定时协程循环与确定性单测直接调用）。
    suspend fun checkOnce(): List<SubagentStallReport> {
        val now = clock()
        val tracked = synchronized(lock) { entries.values.map { it.agentId to it.parentSessionId } }
        val waitingByAgent = tracked.associate { (aid, pid) -> aid to isAwaitingApproval(aid, pid) }
        val candidates = mutableListOf<Pair<SubagentStallReport, Long>>()

        synchronized(lock) {
            val iterator = entries.values.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (!isStillRunning(entry.agentId)) {
                    iterator.remove()
                    continue
                }
                val liveWaiting = waitingByAgent[entry.agentId] == true
                syncApprovalLocked(entry, liveWaiting, now)
                if (entry.pauseStartedAt != null) continue

                val stalledMs = (now - entry.lastProgressAt - entry.pausedAccumulatedMs).coerceAtLeast(0L)
                if (stalledMs >= entry.nextReportAtElapsedMs) {
                    val toolElapsed = entry.activeToolStartedAt?.let { (now - it).coerceAtLeast(0L) }
                    val report = SubagentStallReport(
                        agentId = entry.agentId,
                        parentSessionId = entry.parentSessionId,
                        title = entry.title,
                        stalledMs = stalledMs,
                        activeTool = entry.activeTool,
                        activeToolElapsedMs = toolElapsed,
                        reportIndex = entry.notifiedCount + 1,
                    )
                    candidates += report to entry.lastProgressAt
                }
            }
        }

        val delivered = mutableListOf<SubagentStallReport>()
        for ((report, snapshotProgressAt) in candidates) {
            // 出队前二次复核：确认子代理仍在运行、未切入审批、且自快照以来无新进展。
            if (isAwaitingApproval(report.agentId, report.parentSessionId)) continue
            val confirmed = synchronized(lock) {
                val entry = entries[report.agentId] ?: return@synchronized false
                if (!isStillRunning(entry.agentId)) {
                    entries.remove(report.agentId)
                    return@synchronized false
                }
                if (entry.lastProgressAt != snapshotProgressAt) return@synchronized false
                if (entry.pauseStartedAt != null) return@synchronized false
                entry.notifiedCount += 1
                entry.currentIntervalMs = (entry.currentIntervalMs * 2L).coerceAtMost(maxThresholdMs)
                entry.nextReportAtElapsedMs = report.stalledMs + entry.currentIntervalMs
                true
            }
            if (!confirmed) continue
            try {
                onStallReport(report)
                delivered += report
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "投递子代理停滞提醒失败：${report.agentId}", e)
            }
        }
        return delivered
    }

    private fun syncApprovalLocked(entry: Entry, waiting: Boolean, now: Long) {
        if (waiting) {
            if (entry.pauseStartedAt == null) {
                entry.pauseStartedAt = now
            }
        } else {
            val started = entry.pauseStartedAt
            if (started != null) {
                entry.pausedAccumulatedMs += (now - started).coerceAtLeast(0L)
                entry.pauseStartedAt = null
            }
        }
    }

    companion object {
        const val DEFAULT_INITIAL_THRESHOLD_MS: Long = 15L * 60_000L
        const val DEFAULT_MAX_THRESHOLD_MS: Long = 4L * 60L * 60_000L
        const val DEFAULT_CHECK_INTERVAL_MS: Long = 30_000L
        private const val TAG = "SubagentStallMonitor"
    }
}
