package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.process.ManagedProcessSnapshot
import com.mine.mio.core.workenv.process.ProcessLogReader
import com.mine.mio.core.workenv.process.ProcessState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

// 工作区终端进程只读投影提供者（JobProvider SHELL 插槽实现）：
// 直接映射 ProcessSessionManager，支持在 RUNNING 与终态实时读取尾部日志，后台中心与 job_output 零重复状态。
class WorkEnvJobProvider(
    private val engine: WorkEnvEngine,
) : JobProvider, BackgroundJobCenter {

    override val kind: JobKind = JobKind.SHELL

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = engine.processes.snapshots
        .map { all ->
            all.values
                .sortedByDescending { it.startedAt }
                .map { it.toSnapshot() }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override suspend fun readOutput(id: String): String = withContext(Dispatchers.IO) {
        val snap = engine.processes.find(id) ?: return@withContext ""
        ProcessLogReader.readTail(snap.logFile, MAX_CENTER_OUTPUT_CHARS).text
    }

    override fun cancel(id: String) {
        engine.processes.stop(id)
    }

    companion object {
        private const val MAX_CENTER_OUTPUT_CHARS = 20_000
    }
}

private fun ProcessState.toStateName(): String = when (this) {
    ProcessState.RUNNING -> "running"
    ProcessState.FINISHED -> "finished"
    ProcessState.FAILED -> "failed"
    ProcessState.CANCELLED -> "cancelled"
}

private fun ManagedProcessSnapshot.toSnapshot() = BackgroundJobSnapshot(
    id = id,
    envId = envId,
    command = command,
    state = state.toStateName(),
    startedAt = startedAt,
    finishedAt = finishedAt,
    exit = exit,
    error = error,
    kind = JobKind.SHELL,
    title = command,
    sessionId = sessionId.ifBlank { null },
    summary = buildString {
        if (isDaemon) append("daemon")
        exit?.let {
            if (isNotEmpty()) append(" · ")
            append("exit=$it")
        }
    },
    artifacts = listOf(JobArtifact("log", "jobs/$id.log", "终端日志")),
)
