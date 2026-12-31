package com.mine.mio.feature.container

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerStats

// 列表条目：工作环境实体 + 容器状态 + 容器文件统计。
data class ContainerSummary(
    val container: Container,
    val stats: ContainerStats = ContainerStats(0, 0L),
    val statsLoaded: Boolean = false,
    val containerStatus: ContainerRuntimeStatus = ContainerRuntimeStatus.NotInstalled,
)

// 工作环境列表页 UI 状态（纯多容器环境列表 + 简洁新建/删除弹窗）。
data class ContainerUiState(
    val summaries: List<ContainerSummary> = emptyList(),
    val loaded: Boolean = true,
    val supportsContainer: Boolean = false,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: ContainerSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
