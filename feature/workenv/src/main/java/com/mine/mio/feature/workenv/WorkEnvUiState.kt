package com.mine.mio.feature.workenv

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats

// 列表条目：工作环境实体 + 容器状态 + 容器文件统计。
data class WorkEnvSummary(
    val workEnv: WorkEnv,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val statsLoaded: Boolean = false,
    val containerStatus: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
)

// 工作环境列表页 UI 状态（纯多容器环境列表 + 简洁新建/删除弹窗）。
data class WorkEnvUiState(
    val summaries: List<WorkEnvSummary> = emptyList(),
    val loaded: Boolean = true,
    val supportsContainer: Boolean = false,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
