package com.mine.mio.feature.flow

import com.mine.mio.core.model.FlowGraph

// 流程图列表页 UI 状态（弹窗态独立于列表流）。
data class FlowListUiState(
    val flows: List<FlowGraph> = emptyList(),
    val loaded: Boolean = true,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: FlowGraph? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
