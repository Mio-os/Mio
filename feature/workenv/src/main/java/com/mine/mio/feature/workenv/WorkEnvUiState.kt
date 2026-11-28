package com.mine.mio.feature.workenv

import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats

// 列表条目：实体 + 体量快照；statsLoaded 标记统计是否算完（卡片先出、占位后补）。
data class WorkEnvSummary(
    val workEnv: WorkEnv,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val statsLoaded: Boolean = false,
)

// 工作环境列表页 UI 状态。
data class WorkEnvUiState(
    val summaries: List<WorkEnvSummary> = emptyList(),
    val loaded: Boolean = true,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
