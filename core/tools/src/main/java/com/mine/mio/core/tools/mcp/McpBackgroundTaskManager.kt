package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.formatJobSettlementText
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

// MCP 2026-07-28 tasks 后台作业管理器（JobProvider MCP 插槽实现，进程内内存态）：
// 仅在调用方显式传 background=true 且服务端返回 taskId 时接管后台轮询，终态经 BackgroundResultSink 回流。
class McpBackgroundTaskManager(
    private val sink: BackgroundResultSink? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : JobProvider {

    override val kind: JobKind = JobKind.MCP

    private data class Entry(
        val snapshot: BackgroundJobSnapshot,
        val output: String = "",
        val runner: Job? = null,
        val cancelledByUser: AtomicBoolean = AtomicBoolean(false),
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val _jobs = MutableStateFlow<List<BackgroundJobSnapshot>>(emptyList())
    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = _jobs.asStateFlow()

    internal fun start(
        serverName: String,
        toolName: String,
        session: McpSession,
        taskId: String,
        initial: JsonObject,
        timeoutMs: Long,
        imageOutDir: File?,
        call: ToolCallContext,
        notify: Boolean,
        media: MediaRepository? = null,
    ): String {
        val jobId = "mcp-${UUID.randomUUID().toString().take(8)}"
        val title = if (serverName.isNotBlank()) "$serverName / $toolName" else toolName
        val startedAt = nowMillis()
        val initialSnap = BackgroundJobSnapshot(
            id = jobId,
            state = "running",
            startedAt = startedAt,
            kind = JobKind.MCP,
            title = title,
            sessionId = call.sessionId.takeIf(String::isNotBlank),
            summary = "taskId=$taskId",
        )
        val flag = AtomicBoolean(false)
        entries[jobId] = Entry(initialSnap, cancelledByUser = flag)
        publish()

        val runner = scope.launch {
            try {
                val settled = withTimeout(timeoutMs) {
                    pollMcpTask(session, taskId, initial, timeoutMs)
                }
                val parsed = McpResultParser.parseToolResult(settled, imageOutDir, media)
                val artifacts = parsed.images.mapIndexed { idx, path ->
                    JobArtifact("image", path, "MCP 图片 ${idx + 1}")
                }
                val succeeded = !parsed.isError
                val finalState = if (succeeded) "finished" else "failed"
                val errorText = if (succeeded) null else parsed.text.take(200).ifBlank { "MCP 后台任务执行失败" }
                finish(jobId, finalState, parsed.text, errorText, artifacts, notify, call)
            } catch (cancel: CancellationException) {
                if (!flag.get()) {
                    // 非用户取消（例如超时）按失败收口并可回流；若父作用域取消则直接透传。
                    val timeoutMsg = "MCP 后台任务超过 ${timeoutMs / 1000} 秒未完成，已中断。"
                    if (cancel is kotlinx.coroutines.TimeoutCancellationException) {
                        finish(jobId, "failed", timeoutMsg, timeoutMsg, emptyList(), notify, call)
                        return@launch
                    }
                    markCancelled(jobId)
                }
                throw cancel
            } catch (e: Exception) {
                val msg = e.message?.takeIf(String::isNotBlank) ?: "MCP 后台任务失败"
                finish(jobId, "failed", msg, msg, emptyList(), notify, call)
            }
        }
        entries.computeIfPresent(jobId) { _, cur -> cur.copy(runner = runner) }
        return jobId
    }

    override suspend fun readOutput(id: String): String = entries[id]?.output.orEmpty()

    override fun cancel(id: String) {
        val entry = entries[id] ?: return
        if (entry.snapshot.state != "running") return
        entry.cancelledByUser.set(true)
        entry.runner?.cancel()
        markCancelled(id)
    }

    private fun markCancelled(id: String) {
        entries.computeIfPresent(id) { _, cur ->
            if (cur.snapshot.state != "running") cur
            else cur.copy(snapshot = cur.snapshot.copy(state = "cancelled", finishedAt = nowMillis()))
        }
        pruneTerminalEntries()
        publish()
    }

    private suspend fun finish(
        id: String,
        state: String,
        output: String,
        error: String?,
        artifacts: List<JobArtifact>,
        notify: Boolean,
        call: ToolCallContext,
    ) {
        var title = ""
        entries.computeIfPresent(id) { _, cur ->
            title = cur.snapshot.title
            cur.copy(
                snapshot = cur.snapshot.copy(
                    state = state,
                    finishedAt = nowMillis(),
                    error = error,
                    artifacts = artifacts,
                    summary = if (error != null) error.take(80) else output.lineSequence().firstOrNull().orEmpty().take(80),
                ),
                output = output,
            )
        }
        pruneTerminalEntries()
        publish()
        val succeeded = state == "finished"
        val eventText = formatJobSettlementText(
            jobId = id,
            kindLabel = "MCP 作业",
            title = title,
            succeeded = succeeded,
            body = output,
            artifacts = artifacts,
        )
        sink?.submit(
            AgentEvent(
                jobId = id,
                sessionId = call.sessionId,
                kind = if (succeeded) AgentEvent.Kind.FINISHED else AgentEvent.Kind.FAILED,
                text = eventText,
                source = AgentEvent.Source.BACKGROUND,
                context = call.context.continuation(),
                notify = notify,
                artifacts = artifacts,
                jobKind = JobKind.MCP,
            ),
        )
    }

    private fun pruneTerminalEntries() {
        val terminal = entries.values.filter { it.snapshot.state != "running" }
        if (terminal.size <= MAX_TERMINAL_ENTRIES) return
        terminal.sortedBy { it.snapshot.finishedAt ?: it.snapshot.startedAt }
            .take(terminal.size - MAX_TERMINAL_ENTRIES)
            .forEach { entries.remove(it.snapshot.id) }
    }

    private fun publish() {
        _jobs.value = entries.values
            .map { it.snapshot }
            .sortedByDescending { it.startedAt }
    }

    private companion object {
        const val MAX_TERMINAL_ENTRIES = 100
    }
}
