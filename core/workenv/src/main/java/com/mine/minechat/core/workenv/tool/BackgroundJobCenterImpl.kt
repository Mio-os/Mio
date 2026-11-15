package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.BackgroundJobCenter
import com.mine.minechat.core.domain.tool.BackgroundJobSnapshot
import com.mine.minechat.core.workenv.WorkEnvEngine
import com.mine.minechat.core.workenv.linuxenv.BackgroundJobState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

// 后台作业可见面实现：包装引擎注册表状态流（startedAt 降序），取消直通注册表。
// 独立常驻作用域：UI 面板关闭后流仍活着，作业状态不丢订阅即不丢更新。
internal class BackgroundJobCenterImpl(
    private val engine: WorkEnvEngine,
) : BackgroundJobCenter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = engine.bgJobs.snapshots
        .map { all ->
            all.values
                .sortedByDescending { it.startedAt }
                .map { it.toSnapshot() }
        }
        .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    override suspend fun readOutput(id: String): String = withContext(Dispatchers.IO) {
        engine.bgJobs.find(id)?.readOutput().orEmpty()
    }

    override fun cancel(id: String) {
        engine.bgJobs.cancel(id)
    }
}

// 枚举 → 快照 state 字符串（UI 与工具回话共用词表）
private fun BackgroundJobState.toStateName(): String = when (this) {
    BackgroundJobState.RUNNING -> "running"
    BackgroundJobState.FINISHED -> "finished"
    BackgroundJobState.FAILED -> "failed"
    BackgroundJobState.CANCELLED -> "cancelled"
}

private fun com.mine.minechat.core.workenv.linuxenv.BackgroundJob.toSnapshot() = BackgroundJobSnapshot(
    id = id,
    envId = envId,
    command = command,
    state = state.toStateName(),
    startedAt = startedAt,
    finishedAt = finishedAt,
    exit = exit,
    error = error,
)
