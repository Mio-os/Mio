package com.mine.mio.feature.chat.notify

import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.AgentTerminalKind
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

// 前台可见聊天页宿主口：只由处于前台栈顶的 ChatScreen 附着，主线程同步判定并直接消费错误提示。
internal interface VisibleSessionPromptHost {
    val sessionId: String?
    fun showError(message: String): Boolean
}

// 应用级轻量终态提醒路由（Step 0-A 唯一所有者）：
// 1) 在接收本进程新任务前附着，不依赖打开聊天页，不拉起 ChatGenerationHost/Markdown/历史窗口；
// 2) 先订阅低频有序 terminalEvents，再对本进程启动后已落终态的运行做一次有界补查（不自动补发上个进程遗留的冷启动失败）；
// 3) 按 (runId, kind) 做有界内存去重，主线程同步二选一：用户正看该会话走 Snackbar，否则走系统通知。
class ChatRunNotificationRouter internal constructor(
    private val presentation: AgentPresentation,
    private val queries: AgentQueries,
    private val isForeground: StateFlow<Boolean>,
    private val postSystemFailure: (sessionId: String, runId: String, message: String) -> Boolean,
    private val processStartedAtMs: Long = System.currentTimeMillis(),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val maxDedupEntries: Int = DEFAULT_DEDUP_CAPACITY,
) {
    private data class TerminalKey(val runId: String, val kind: AgentTerminalKind)

    private val started = AtomicBoolean(false)
    private val dedupLock = Any()
    private val dedupQueue = ArrayDeque<TerminalKey>()
    private val dedupSet = HashSet<TerminalKey>()
    // 已进入终态并完成处置的 runId（与有界 dedupQueue 联动，不随 dedupQueue 淘汰而重新获得补查资格；RUNNING 不写入）。
    private val settledBackfillRuns = HashSet<String>()

    @Volatile
    private var activeHost: VisibleSessionPromptHost? = null

    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        // 单协程严格保证 terminalEvents 订阅先于启动补查附着（CoroutineStart.UNDISPATCHED 立即挂上收集器），
        // 消除独立双 launch 竞态窗口导致的早期失败丢失。
        scope.launch {
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                presentation.terminalEvents.collect { event ->
                    handleTerminal(event)
                }
            }
            backfillInProcessTerminals()
            collector.join()
        }
    }

    internal fun attachHost(host: VisibleSessionPromptHost) {
        activeHost = host
    }

    internal fun detachHost(host: VisibleSessionPromptHost) {
        if (activeHost === host) activeHost = null
    }

    // 启动间隙有界补查：只补查本进程（startedAt >= processStartedAtMs）已落真实终态且尚未被处置的 FAILED，
    // 非终态（QUEUED / RUNNING）绝不提前退出资格；冷启动遗留旧失败保留给查询入口，不自动弹窗。
    internal suspend fun backfillInProcessTerminals() {
        val snapshot = com.mine.mio.core.domain.coroutines.runSuspendCatching { queries.runs() }.getOrElse {
            MineLog.w(TAG, "终态补查失败", it)
            return
        }
        for (run in snapshot) {
            if (run.startedAt < processStartedAtMs) continue
            if (!run.state.isTerminal()) continue
            if (isBackfillSettled(run.runId)) continue
            if (run.state == AgentRunView.State.FAILED) {
                handleTerminal(
                    AgentTerminalEvent(
                        sessionId = run.sessionId,
                        runId = run.runId,
                        kind = AgentTerminalKind.FAILED,
                        replyId = run.resultMessageId,
                        message = formatRunFailureCode(run.failureCode) ?: DEFAULT_FAILURE_TEXT,
                    ),
                )
            } else {
                markBackfillSettled(run.runId)
            }
        }
    }

    private fun AgentRunView.State.isTerminal(): Boolean = when (this) {
        AgentRunView.State.COMPLETED,
        AgentRunView.State.FAILED,
        AgentRunView.State.CANCELLED,
        AgentRunView.State.INTERRUPTED,
        AgentRunView.State.SKIPPED,
        -> true
        AgentRunView.State.QUEUED,
        AgentRunView.State.RUNNING,
        -> false
    }

    internal suspend fun handleTerminal(event: AgentTerminalEvent) {
        val key = TerminalKey(event.runId, event.kind)
        if (!recordDedupAndSettle(key)) return
        // 普通取消 / 进程中断 / 完成不由此处弹失败通知（完成预览通知仍由持久化交付通道负责）。
        if (event.kind != AgentTerminalKind.FAILED) return
        val text = event.message?.takeIf { it.isNotBlank() } ?: DEFAULT_FAILURE_TEXT
        withContext(mainDispatcher) {
            val host = activeHost
            val handledInForeground = isForeground.value &&
                host != null &&
                host.sessionId == event.sessionId &&
                host.showError(text)
            if (!handledInForeground) {
                postSystemFailure(event.sessionId, event.runId, text)
            }
        }
    }

    private fun isBackfillSettled(runId: String): Boolean = synchronized(dedupLock) {
        runId in settledBackfillRuns
    }

    private fun markBackfillSettled(runId: String) {
        synchronized(dedupLock) { settledBackfillRuns.add(runId) }
    }

    private fun recordDedupAndSettle(key: TerminalKey): Boolean = synchronized(dedupLock) {
        // 同一 runId 一旦进入终态处置，同时退出重复事件分派与启动补查资格，
        // 绝不因有界 dedupQueue 淘汰而让迟到终态事件（如 TurnEnded(failed)）或补查再次提醒。
        if (!settledBackfillRuns.add(key.runId)) return false
        if (!dedupSet.add(key)) return false
        dedupQueue.addLast(key)
        while (dedupQueue.size > maxDedupEntries) {
            val evicted = dedupQueue.removeFirst()
            dedupSet.remove(evicted)
        }
        true
    }

    private fun formatRunFailureCode(code: String?): String? {
        val raw = code?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return when (raw.lowercase()) {
            "doom_loop_tripped" -> "检测到重复失败循环，已安全熔断"
            "terminal_commit_failed", "receipt_not_committed" -> "未能保存任务结果"
            "turn_failed" -> "本轮执行失败"
            else -> raw
        }
    }

    private companion object {
        const val TAG = "ChatRunNotifyRouter"
        const val DEFAULT_DEDUP_CAPACITY = 512
        const val DEFAULT_FAILURE_TEXT = "生成失败"
    }
}
