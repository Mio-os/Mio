package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvStats

/** 单个工作环境的列表摘要：实体 + 体量快照（卡片副标题与删除弹窗文案用）。 */
data class WorkEnvSummary(
    val workEnv: WorkEnv,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
)

/** 工作环境列表页 UI 状态。 */
data class WorkEnvUiState(
    val summaries: List<WorkEnvSummary> = emptyList(),
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}

/**
 * 字节数人读格式（B / KB / MB，列表副标题与设置页「占用」共用——feature 内两处消费，
 * 不进 designsystem：跨 feature 无第二消费方，两次法则未满）。
 */
internal fun formatWorkEnvBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}
