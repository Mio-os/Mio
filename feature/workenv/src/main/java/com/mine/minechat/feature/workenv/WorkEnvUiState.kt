package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvStats

// 列表条目：实体 + 体量快照；statsLoaded 标记统计是否算完（卡片先出、占位后补）。
data class WorkEnvSummary(
    val workEnv: WorkEnv,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val statsLoaded: Boolean = false,
)

// 工作环境列表页 UI 状态。
data class WorkEnvUiState(
    val summaries: List<WorkEnvSummary> = emptyList(),
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}

// 字节数人读格式（B/KB/MB），本 feature 列表与设置页共用。
internal fun formatWorkEnvBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}
