package com.mine.minechat.feature.flow

import com.mine.minechat.core.model.FlowGraph

/** 流程图列表页 UI 状态（弹窗态独立于列表流，不进列表数据）。 */
data class FlowListUiState(
    val flows: List<FlowGraph> = emptyList(),
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: FlowGraph? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
