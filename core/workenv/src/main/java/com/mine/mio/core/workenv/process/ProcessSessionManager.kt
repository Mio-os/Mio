package com.mine.mio.core.workenv.process

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import com.mine.mio.core.domain.coroutines.runSuspendCatching

enum class ProcessState { RUNNING, FINISHED, FAILED, CANCELLED }

// 统一受管终端进程快照：供 workenv_process 工具、WorkEnvJobProvider 与后台中心共用。
data class ManagedProcessSnapshot(
    val id: String,
    val envId: String,
    val sessionId: String,
    val workspaceBindingId: String,
    val command: String,
    val cwd: String,
    val mode: String,
    val isDaemon: Boolean,
    val startedAt: Long,
    val finishedAt: Long?,
    val state: ProcessState,
    val exit: Int?,
    val error: String?,
    val logFile: File,
    val outputLimitExceeded: Boolean = false,
) {
    val elapsedMs: Long get() = (finishedAt ?: System.currentTimeMillis()) - startedAt
    val logBytes: Long get() = if (logFile.isFile) logFile.length() else 0L
}

// 启动结果两态：在 waitMs 内结束 = Completed（同步返回）；否则平滑晋升后台 = Backgrounded（进程持续存活）。
sealed interface ProcessStartOutcome {
    data class Completed(
        val snapshot: ManagedProcessSnapshot,
        val summary: ProcessLogReader.InlineSummary,
    ) : ProcessStartOutcome

    data class Backgrounded(
        val snapshot: ManagedProcessSnapshot,
        val promotedFromTimeout: Boolean,
        val tailPreview: String,
    ) : ProcessStartOutcome
}

sealed interface SendInputOutcome {
    data class Sent(val bytes: Int, val note: String) : SendInputOutcome
    data class Rejected(val reason: String) : SendInputOutcome
}

// 统一终端进程生命周期管理器：
// - 启动前创建 jobs/<id>.log，stdout+stderr 实时直写文件，运行第 0 秒起即可增量/尾读；
// - 前台等待 waitMs 内完成则同步返回，超时不杀进程直接平滑晋升后台；
// - 保活 stdin 供 workenv_process(action="input") 交互输入；
// - 独立后台进程设 256MB 输出软上限 watchdog 与可选硬超时（isDaemon=true 免硬超时）。
class ProcessSessionManager(
    private val jobsDir: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = { System.currentTimeMillis() },
    private val maxLogBytes: Long = DEFAULT_MAX_LOG_BYTES,
    private val watchdogIntervalMs: Long = DEFAULT_WATCHDOG_INTERVAL_MS,
) {
    private enum class DeliveryMode { FOREGROUND, SYNC_SETTLED, BACKGROUNDED }

    private class LiveEntry(
        val handle: ManagedProcessHandle,
        val monitorJob: Job,
        val completion: CompletableDeferred<ManagedProcessSnapshot>,
        val deliveryMode: AtomicReference<DeliveryMode>,
        val stopRequested: AtomicBoolean = AtomicBoolean(false),
        val settled: AtomicBoolean = AtomicBoolean(false),
    )

    private val entries = ConcurrentHashMap<String, ManagedProcessSnapshot>()
    private val live = ConcurrentHashMap<String, LiveEntry>()

    private val _snapshots = MutableStateFlow<Map<String, ManagedProcessSnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, ManagedProcessSnapshot>> = _snapshots.asStateFlow()

    private fun publish() {
        _snapshots.value = entries.toMap()
    }

    suspend fun launch(
        envId: String,
        sessionId: String,
        workspaceBindingId: String,
        command: String,
        cwd: String,
        mode: String,
        runInBackground: Boolean,
        isDaemon: Boolean,
        waitMs: Long,
        backgroundTimeoutMs: Long,
        notifyAfterMs: Long? = null,
        onBackgroundSettled: (suspend (ManagedProcessSnapshot) -> Unit)? = null,
        onProgressReminder: (suspend (ManagedProcessSnapshot, tailPreview: String) -> Unit)? = null,
        starter: (logFile: File) -> ManagedProcessHandle,
    ): ProcessStartOutcome {
        val globalActive = live.size
        if (globalActive >= MAX_ACTIVE_GLOBAL) {
            throw IllegalStateException("全局活跃受管进程数已达上限（$globalActive/$MAX_ACTIVE_GLOBAL），请先停止空闲进程。")
        }
        if (sessionId.isNotBlank()) {
            val sessionActive = entries.values.count { it.sessionId == sessionId && it.state == ProcessState.RUNNING }
            if (sessionActive >= MAX_ACTIVE_PER_SESSION) {
                throw IllegalStateException("当前会话活跃受管进程数已达上限（$sessionActive/$MAX_ACTIVE_PER_SESSION），请先停止空闲进程。")
            }
        }
        val id = "proc-" + UUID.randomUUID().toString().take(8)
        val logFile = File(jobsDir, "$id.log")
        val handle = starter(logFile)
        val startedAt = now()
        val initial = ManagedProcessSnapshot(
            id = id,
            envId = envId,
            sessionId = sessionId,
            workspaceBindingId = workspaceBindingId,
            command = command,
            cwd = cwd,
            mode = mode,
            isDaemon = isDaemon,
            startedAt = startedAt,
            finishedAt = null,
            state = ProcessState.RUNNING,
            exit = null,
            error = null,
            logFile = logFile,
        )
        entries[id] = initial
        publish()

        val deliveryMode = AtomicReference(if (runInBackground) DeliveryMode.BACKGROUNDED else DeliveryMode.FOREGROUND)
        val completion = CompletableDeferred<ManagedProcessSnapshot>()
        val stopRequested = AtomicBoolean(false)
        val settled = AtomicBoolean(false)

        suspend fun settle(next: ManagedProcessSnapshot, notifyIfBackground: Boolean) {
            if (!settled.compareAndSet(false, true)) return
            // 与超时晋升严格互斥：若仍在前台等待，原子标为 SYNC_SETTLED 且不发后台通知；
            // 若已晋升/显式后台，则仅走后台通知回调，绝不双发。
            val claimedSync = deliveryMode.compareAndSet(DeliveryMode.FOREGROUND, DeliveryMode.SYNC_SETTLED)
            entries[id] = next
            live.remove(id)
            pruneCompletedEntries()
            publish()
            completion.complete(next)
            if (!claimedSync && notifyIfBackground && deliveryMode.get() == DeliveryMode.BACKGROUNDED && onBackgroundSettled != null) {
                runSuspendCatching { onBackgroundSettled(next) }
            }
        }

        val monitor = scope.launch {
            var lastWatchdogAt = startedAt
            var reminderSent = false
            val deadline = if (isDaemon) Long.MAX_VALUE else startedAt + backgroundTimeoutMs
            try {
                while (true) {
                    val exited = handle.awaitExit(POLL_SLICE_MS)
                    val currentNow = now()
                    if (stopRequested.get()) {
                        handle.destroyTree()
                        settle(
                            initial.copy(
                                state = ProcessState.CANCELLED,
                                finishedAt = currentNow,
                                error = "已停止",
                            ),
                            notifyIfBackground = false,
                        )
                        return@launch
                    }
                    if (exited) {
                        val exit = handle.exitCode ?: -1
                        settle(
                            initial.copy(
                                state = ProcessState.FINISHED,
                                exit = exit,
                                finishedAt = currentNow,
                            ),
                            notifyIfBackground = true,
                        )
                        return@launch
                    }
                    if (!isDaemon && deliveryMode.get() == DeliveryMode.BACKGROUNDED && currentNow >= deadline) {
                        handle.destroyTree()
                        settle(
                            initial.copy(
                                state = ProcessState.FAILED,
                                exit = -1,
                                finishedAt = currentNow,
                                error = "后台运行超时终止（输出已保留在日志文件）",
                            ),
                            notifyIfBackground = true,
                        )
                        return@launch
                    }
                    if (notifyAfterMs != null && !reminderSent &&
                        deliveryMode.get() == DeliveryMode.BACKGROUNDED &&
                        currentNow >= startedAt + notifyAfterMs
                    ) {
                        reminderSent = true
                        val currentSnap = entries[id] ?: initial
                        val tail = ProcessLogReader.readTail(logFile, ProcessLogReader.DEFAULT_TAIL_PREVIEW_CHARS).text
                        if (onProgressReminder != null) {
                            runSuspendCatching { onProgressReminder(currentSnap, tail) }
                        }
                    }
                    if (currentNow - lastWatchdogAt >= watchdogIntervalMs) {
                        lastWatchdogAt = currentNow
                        if (logFile.isFile && logFile.length() > maxLogBytes) {
                            handle.destroyTree()
                            settle(
                                initial.copy(
                                    state = ProcessState.FAILED,
                                    exit = EXIT_KILLED,
                                    finishedAt = currentNow,
                                    error = "输出文件超过 ${ProcessLogReader.formatBytes(maxLogBytes)} 上限已终止",
                                    outputLimitExceeded = true,
                                ),
                                notifyIfBackground = true,
                            )
                            return@launch
                        }
                    }
                }
            } catch (e: CancellationException) {
                handle.destroyTree()
                withContext(NonCancellable) {
                    settle(
                        initial.copy(
                            state = ProcessState.CANCELLED,
                            finishedAt = now(),
                            error = "已停止",
                        ),
                        notifyIfBackground = false,
                    )
                }
                throw e
            } catch (e: Exception) {
                handle.destroyTree()
                settle(
                    initial.copy(
                        state = ProcessState.FAILED,
                        finishedAt = now(),
                        error = e.message ?: e.javaClass.simpleName,
                    ),
                    notifyIfBackground = true,
                )
            }
        }

        val entry = LiveEntry(handle, monitor, completion, deliveryMode, stopRequested, settled)
        live[id] = entry

        if (runInBackground) {
            return ProcessStartOutcome.Backgrounded(
                snapshot = entries[id] ?: initial,
                promotedFromTimeout = false,
                tailPreview = "",
            )
        }

        val finished = try {
            withTimeoutOrNull(waitMs.coerceAtLeast(1L)) { completion.await() }
        } catch (e: CancellationException) {
            // 仍在同步等待期即被调用方取消（用户点停止）：直接回收进程树
            if (deliveryMode.get() == DeliveryMode.FOREGROUND) {
                stopRequested.set(true)
                handle.destroyTree()
                monitor.cancel()
            }
            throw e
        }

        if (finished != null) {
            return ProcessStartOutcome.Completed(
                snapshot = finished,
                summary = ProcessLogReader.readHeadAndTail(logFile),
            )
        }

        // 超时晋升后台：CAS 抢占权；若 monitor 同瞬间已按 SYNC_SETTLED 结算，直接同步返回零重复通知
        if (!deliveryMode.compareAndSet(DeliveryMode.FOREGROUND, DeliveryMode.BACKGROUNDED)) {
            val done = completion.await()
            return ProcessStartOutcome.Completed(
                snapshot = done,
                summary = ProcessLogReader.readHeadAndTail(logFile),
            )
        }
        val preview = ProcessLogReader.readTail(logFile, ProcessLogReader.DEFAULT_TAIL_PREVIEW_CHARS).text
        return ProcessStartOutcome.Backgrounded(
            snapshot = entries[id] ?: initial,
            promotedFromTimeout = true,
            tailPreview = preview,
        )
    }

    fun listForSession(sessionId: String): List<ManagedProcessSnapshot> =
        entries.values
            .filter { sessionId.isBlank() || it.sessionId == sessionId }
            .sortedByDescending { it.startedAt }

    fun find(id: String, sessionId: String? = null): ManagedProcessSnapshot? =
        entries[id]?.takeIf { sessionId.isNullOrBlank() || it.sessionId == sessionId }

    fun readOutput(
        id: String,
        offsetBytes: Long = 0L,
        limitChars: Int = ProcessLogReader.DEFAULT_LIMIT_CHARS,
        tailChars: Int? = null,
    ): ProcessLogReader.LogSlice? {
        val snap = entries[id] ?: return null
        return if (tailChars != null) {
            ProcessLogReader.readTail(snap.logFile, tailChars)
        } else {
            ProcessLogReader.readSlice(snap.logFile, offsetBytes, limitChars)
        }
    }

    fun sendInput(
        id: String,
        text: String? = null,
        appendNewline: Boolean = true,
        signal: String? = null,
    ): SendInputOutcome {
        val entry = live[id]
            ?: return SendInputOutcome.Rejected("进程 $id 未在运行（已结束或不存在），无法发送输入。")
        if (!entry.handle.isAlive) {
            return SendInputOutcome.Rejected("进程 $id 已退出，无法发送输入。")
        }
        return when (signal?.trim()?.lowercase()) {
            "ctrl_c", "sigint" -> {
                entry.handle.sendInterrupt()
                SendInputOutcome.Sent(1, "已发送 Ctrl+C 中断字符")
            }
            "eof" -> {
                entry.handle.sendEof()
                SendInputOutcome.Sent(0, "已关闭标准输入（EOF）")
            }
            null, "" -> {
                val raw = text ?: return SendInputOutcome.Rejected("缺少 input 或 signal 参数。")
                val payload = if (appendNewline && !raw.endsWith("\n")) "$raw\n" else raw
                val bytes = payload.toByteArray(Charsets.UTF_8)
                runCatching { entry.handle.writeInput(bytes) }
                    .fold(
                        onSuccess = { SendInputOutcome.Sent(bytes.size, "已写入 ${bytes.size} 字节到标准输入") },
                        onFailure = { SendInputOutcome.Rejected("写入标准输入失败：${it.message ?: it.javaClass.simpleName}") },
                    )
            }
            else -> SendInputOutcome.Rejected("不支持的 signal：$signal（仅支持 ctrl_c / eof）。")
        }
    }

    fun stop(id: String): ManagedProcessSnapshot? {
        val snap = entries[id] ?: return null
        if (snap.state != ProcessState.RUNNING) return snap
        val entry = live[id]
        if (entry != null) {
            // 先置位再杀树，防止 monitor 在 awaitExit 返回瞬间误判为自然 FINISHED
            entry.stopRequested.set(true)
            entry.handle.destroyTree()
            entry.monitorJob.cancel()
        }
        return entries[id] ?: snap
    }

    fun shutdown() {
        live.values.toList().forEach { entry ->
            entry.stopRequested.set(true)
            runCatching { entry.handle.destroyTree() }
            entry.monitorJob.cancel()
        }
        live.clear()
    }

    private fun pruneCompletedEntries() {
        val terminal = entries.values.filter { it.state != ProcessState.RUNNING }
        if (terminal.size <= MAX_COMPLETED_ENTRIES) return
        terminal.sortedBy { it.finishedAt ?: it.startedAt }
            .take(terminal.size - MAX_COMPLETED_ENTRIES)
            .forEach { old ->
                entries.remove(old.id)
                runCatching { old.logFile.delete() }
            }
    }

    companion object {
        const val DEFAULT_MAX_LOG_BYTES = 256L * 1024L * 1024L
        const val MAX_ACTIVE_PER_SESSION = 16
        const val MAX_ACTIVE_GLOBAL = 32
        const val MAX_COMPLETED_ENTRIES = 30
        private const val DEFAULT_WATCHDOG_INTERVAL_MS = 2_000L
        private const val POLL_SLICE_MS = 100L
        private const val EXIT_KILLED = 137
    }
}
