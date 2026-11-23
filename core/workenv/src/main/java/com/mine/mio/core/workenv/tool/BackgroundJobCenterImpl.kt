package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.linuxenv.BackgroundJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

// 工作区 Shell 后台作业提供者（JobProvider SHELL 插槽实现），同步兼容 BackgroundJobCenter。
class WorkEnvJobProvider(
    private val engine: WorkEnvEngine,
) : JobProvider, BackgroundJobCenter {

    override val kind: JobKind = JobKind.SHELL

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = engine.bgJobs.snapshots
        .map { all ->
            all.values
                .sortedByDescending { it.startedAt }
                .map { it.toSnapshot() }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override suspend fun readOutput(id: String): String = withContext(Dispatchers.IO) {
        engine.bgJobs.find(id)?.readOutput().orEmpty()
    }

    override fun cancel(id: String) {
        engine.bgJobs.cancel(id)
    }
}

private fun BackgroundJobState.toStateName(): String = when (this) {
    BackgroundJobState.RUNNING -> "running"
    BackgroundJobState.FINISHED -> "finished"
    BackgroundJobState.FAILED -> "failed"
    BackgroundJobState.CANCELLED -> "cancelled"
}

private fun com.mine.mio.core.workenv.linuxenv.BackgroundJob.toSnapshot() = BackgroundJobSnapshot(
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
    summary = exit?.let { "exit=$it" }.orEmpty(),
    artifacts = listOf(JobArtifact("log", "jobs/$id.log", "命令日志")),
)
