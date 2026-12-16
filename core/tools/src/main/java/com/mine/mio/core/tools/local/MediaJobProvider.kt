package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobCancelAction
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.domain.tool.formatJobSettlementText
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.ToolResultContent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val SESSION_OWNER_PREFIX = "session:"

// 媒体后台作业提供者（JobProvider MEDIA 插槽实现）：
// 内存态托管后台 HTTP 生图，并聚合会话级（owner = "session:*"）视频/ComfyUI 任务（创作库 library 严格隔离）。
class MediaJobProvider(
    private val videos: VideoGenerationService? = null,
    private val comfyImages: ComfyImageJobs? = null,
    private val sink: BackgroundResultSink? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : JobProvider {

    override val kind: JobKind = JobKind.MEDIA

    private data class InlineEntry(
        val snapshot: BackgroundJobSnapshot,
        val output: String = "",
        val runner: Job? = null,
        val cancelledByUser: AtomicBoolean = AtomicBoolean(false),
    )

    private val inlineEntries = ConcurrentHashMap<String, InlineEntry>()
    private val videoSnapshots = ConcurrentHashMap<String, BackgroundJobSnapshot>()
    private val comfySnapshots = ConcurrentHashMap<String, BackgroundJobSnapshot>()
    private val settlements = MediaTaskSettlements()
    private val videoSeeded = AtomicBoolean(false)
    private val comfySeeded = AtomicBoolean(false)
    private val videoReady = CompletableDeferred<Unit>()
    private val comfyReady = CompletableDeferred<Unit>()

    private val _jobs = MutableStateFlow<List<BackgroundJobSnapshot>>(emptyList())
    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = _jobs.asStateFlow()

    init {
        videos?.let { svc -> scope.launch { svc.tasks.collect(::onVideoTasks) } }
        comfyImages?.let { img -> scope.launch { img.jobs.collect(::onComfyJobs) } }
    }

    suspend fun awaitInitialSnapshots() {
        if (videos != null) videoReady.await()
        if (comfyImages != null) comfyReady.await()
    }

    fun trackSessionTask(taskId: String, context: RunContext, notify: Boolean, sourceTool: String = "") {
        if (settlements.track(taskId, context, notify, sourceTool)) {
            scope.launch {
                videos?.tasks?.first()?.find { it.id == taskId }?.let { settleVideo(it) }
                comfyImages?.jobs?.first()?.find { it.id == taskId }?.let { settleComfy(it) }
            }
        }
    }

    fun startImageJob(
        title: String,
        sessionId: String,
        context: RunContext = RunContext(),
        notify: Boolean = true,
        sourceTool: String = "generate_image",
        execute: suspend () -> ToolResultContent,
    ): String {
        val jobId = "media-${UUID.randomUUID().toString().take(8)}"
        val flag = AtomicBoolean(false)
        val snap = BackgroundJobSnapshot(
            id = jobId, state = "running", startedAt = nowMillis(), kind = JobKind.MEDIA,
            title = "图片 · ${title.take(60)}", sessionId = sessionId.takeIf(String::isNotBlank),
        )
        inlineEntries[jobId] = InlineEntry(snap, cancelledByUser = flag)
        publish()

        val runner = scope.launch {
            try {
                val result = execute()
                val artifacts = result.images.mapIndexed { idx, uri ->
                    JobArtifact("image", uri, if (result.images.size == 1) "图片作品" else "图片作品 ${idx + 1}")
                }
                val state = if (!result.isError) "finished" else "failed"
                settleInline(jobId, state, result.text, result.text.take(200).takeIf { result.isError }, artifacts, sessionId, context, notify, sourceTool)
            } catch (cancel: CancellationException) {
                if (!flag.get()) markInlineCancelled(jobId)
                throw cancel
            } catch (e: Exception) {
                val msg = e.message?.takeIf(String::isNotBlank) ?: "图片生成失败"
                settleInline(jobId, "failed", msg, msg, emptyList(), sessionId, context, notify, sourceTool)
            }
        }
        inlineEntries.computeIfPresent(jobId) { _, cur -> cur.copy(runner = runner) }
        return jobId
    }

    override suspend fun readOutput(id: String): String {
        inlineEntries[id]?.let { return it.output }
        val snap = videoSnapshots[id] ?: comfySnapshots[id] ?: return ""
        return buildString {
            append(snap.title)
            if (snap.summary.isNotBlank()) append('\n').append(snap.summary)
            if (!snap.error.isNullOrBlank()) append("\n错误：").append(snap.error)
            if (snap.artifacts.isNotEmpty()) append("\n产物：").append(snap.artifacts.joinToString(", ") { it.uri })
        }
    }

    override fun cancel(id: String) {
        inlineEntries[id]?.let { entry ->
            if (entry.snapshot.state == "running") {
                entry.cancelledByUser.set(true)
                entry.runner?.cancel()
                markInlineCancelled(id)
            }
            return
        }
        if (videoSnapshots.containsKey(id)) {
            videos?.let { svc -> scope.launch { runCatching { svc.stopTracking(id) } } }
        }
    }

    private fun markInlineCancelled(id: String) {
        inlineEntries.computeIfPresent(id) { _, cur ->
            if (cur.snapshot.state != "running") cur
            else cur.copy(snapshot = cur.snapshot.copy(state = "cancelled", finishedAt = nowMillis()))
        }
        pruneTerminalInlineEntries()
        publish()
    }

    private suspend fun settleInline(
        id: String, state: String, output: String, error: String?,
        artifacts: List<JobArtifact>, sessionId: String, context: RunContext, notify: Boolean, sourceTool: String,
    ) {
        var title = ""
        inlineEntries.computeIfPresent(id) { _, cur ->
            title = cur.snapshot.title
            cur.copy(
                snapshot = cur.snapshot.copy(
                    state = state, finishedAt = nowMillis(), error = error, artifacts = artifacts,
                    summary = error?.take(80) ?: output.lineSequence().firstOrNull().orEmpty().take(80),
                ),
                output = output,
            )
        }
        pruneTerminalInlineEntries()
        publish()
        sink?.submit(settlement(id, "媒体作业", title, state == "finished", output, artifacts, sessionId,
            context, notify, sourceTool))
    }

    private suspend fun onVideoTasks(all: List<VideoTask>) {
        val sessionTasks = all.filter { it.owner.startsWith(SESSION_OWNER_PREFIX) && it.phase != VideoPhase.DELETED }
        val firstBatch = videoSeeded.compareAndSet(false, true)
        videoSnapshots.clear()
        for (task in sessionTasks) {
            val sid = task.owner.removePrefix(SESSION_OWNER_PREFIX)
            val snap = task.toSnapshot(sid)
            videoSnapshots[task.id] = snap
            val terminal = task.phase in setOf(VideoPhase.DONE, VideoPhase.FAILED, VideoPhase.EXPIRED)
            if (firstBatch && !terminal) settlements.seedActive(task.id)
            if (terminal) settleVideo(task)
        }
        publish()
        videoReady.complete(Unit)
    }

    private suspend fun onComfyJobs(all: List<ImageJob>) {
        val sessionJobs = all.filter { it.owner.startsWith(SESSION_OWNER_PREFIX) }
        val firstBatch = comfySeeded.compareAndSet(false, true)
        comfySnapshots.clear()
        for (job in sessionJobs) {
            val sid = job.owner.removePrefix(SESSION_OWNER_PREFIX)
            val snap = job.toSnapshot(sid, nowMillis())
            comfySnapshots[job.id] = snap
            val terminal = job.state == "已保存" || job.state == "失败"
            if (firstBatch && !terminal) settlements.seedActive(job.id)
            if (terminal) settleComfy(job)
        }
        publish()
        comfyReady.complete(Unit)
    }

    private suspend fun settleVideo(task: VideoTask) {
        if (!task.owner.startsWith(SESSION_OWNER_PREFIX) || task.phase !in setOf(VideoPhase.DONE, VideoPhase.FAILED, VideoPhase.EXPIRED)) return
        val sid = task.owner.removePrefix(SESSION_OWNER_PREFIX)
        val snap = task.toSnapshot(sid)
        val body = if (task.phase == VideoPhase.DONE) "视频已生成并保存。" else task.detail.ifBlank { task.phase.label }
        settlements.ready(settlement(task.id, "视频作业", snap.title, task.phase == VideoPhase.DONE, body,
            snap.artifacts, sid, sourceTool = "generate_video"))?.let { sink?.submit(it) }
    }

    private suspend fun settleComfy(job: ImageJob) {
        if (!job.owner.startsWith(SESSION_OWNER_PREFIX) || job.state !in setOf("已保存", "失败")) return
        val sid = job.owner.removePrefix(SESSION_OWNER_PREFIX)
        val snap = job.toSnapshot(sid, nowMillis())
        val body = if (job.state == "已保存") "图片已生成并保存。" else job.detail.ifBlank { job.state }
        settlements.ready(settlement(job.id, "图片作业", snap.title, job.state == "已保存", body,
            snap.artifacts, sid, sourceTool = "generate_image_advanced"))?.let { sink?.submit(it) }
    }

    private fun settlement(
        id: String, kindLabel: String, title: String, succeeded: Boolean, body: String,
        artifacts: List<JobArtifact>, sessionId: String, context: RunContext = RunContext(),
        notify: Boolean = true, sourceTool: String,
    ) = AgentEvent(
                jobId = id, sessionId = sessionId,
                kind = if (succeeded) AgentEvent.Kind.FINISHED else AgentEvent.Kind.FAILED,
                text = formatJobSettlementText(id, kindLabel, title, succeeded, body, artifacts),
                source = AgentEvent.Source.BACKGROUND, context = context.continuation(),
                notify = notify, artifacts = artifacts, jobKind = JobKind.MEDIA, sourceTool = sourceTool,
        )

    private fun pruneTerminalInlineEntries() {
        val terminal = inlineEntries.values.filter { it.snapshot.state != "running" }
        if (terminal.size <= MAX_TERMINAL_INLINE_ENTRIES) return
        terminal.sortedBy { it.snapshot.finishedAt ?: it.snapshot.startedAt }
            .take(terminal.size - MAX_TERMINAL_INLINE_ENTRIES)
            .forEach { inlineEntries.remove(it.snapshot.id) }
    }

    private fun publish() {
        _jobs.value = buildList {
            inlineEntries.values.forEach { add(it.snapshot) }
            addAll(videoSnapshots.values)
            addAll(comfySnapshots.values)
        }.sortedByDescending { it.startedAt }
    }

    private companion object {
        const val MAX_TERMINAL_INLINE_ENTRIES = 100
    }
}

private fun VideoTask.toSnapshot(sessionId: String): BackgroundJobSnapshot {
    val state = when (phase) {
        VideoPhase.DONE -> "finished"
        VideoPhase.FAILED, VideoPhase.EXPIRED, VideoPhase.PAUSED, VideoPhase.UNKNOWN -> "failed"
        VideoPhase.CANCELLED, VideoPhase.DELETING, VideoPhase.DELETED -> "cancelled"
        else -> "running"
    }
    return BackgroundJobSnapshot(
        id = id, state = state, startedAt = updated, finishedAt = if (state == "running") null else updated,
        error = if (state == "failed") detail.ifBlank { phase.label } else null, kind = JobKind.MEDIA,
        title = "视频 · ${prompt.ifBlank { profileName }.take(60)}", sessionId = sessionId,
        summary = detail.ifBlank { phase.label },
        artifacts = listOfNotNull(reference?.let { JobArtifact("video", it, "视频作品") }),
        cancelAction = if (phase == VideoPhase.SUBMITTING) JobCancelAction.UNSUPPORTED else JobCancelAction.STOP_TRACKING,
    )
}

private fun ImageJob.toSnapshot(sessionId: String, now: Long): BackgroundJobSnapshot {
    val mapped = when (state) { "已保存" -> "finished"; "失败", "已暂停" -> "failed"; else -> "running" }
    return BackgroundJobSnapshot(
        id = id, state = mapped, startedAt = now, finishedAt = if (mapped == "running") null else now,
        error = if (mapped == "failed") detail.ifBlank { state } else null, kind = JobKind.MEDIA,
        title = "图片 · ComfyUI", sessionId = sessionId, summary = detail.ifBlank { state },
        artifacts = listOfNotNull(image?.let { JobArtifact("image", it, "图片作品") }),
        cancelAction = JobCancelAction.UNSUPPORTED,
    )
}
