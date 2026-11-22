package com.mine.minechat.feature.flow

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.component.FlowActionSheet
import com.mine.minechat.feature.flow.component.FlowCreateDialog

// 流程图页签内容，onFlowClick 带整图供编辑页首帧渲染。
@Composable
fun FlowList(
    viewModel: FlowListViewModel,
    onFlowClick: (FlowGraph) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    FlowListContent(
        uiState = uiState,
        onFlowClick = onFlowClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

@Composable
private fun FlowListContent(
    uiState: FlowListUiState,
    onFlowClick: (FlowGraph) -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (FlowGraph) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    // 三点动作弹层目标
    var menuFor by remember { mutableStateOf<FlowGraph?>(null) }

    FlowListBody(
        flows = uiState.flows,
        onFlowClick = onFlowClick,
        onMoreClick = { menuFor = it },
    )

    menuFor?.let { target ->
        FlowActionSheet(
            flow = target,
            onDelete = { onDeleteRequest(target); menuFor = null },
            onDismiss = { menuFor = null },
        )
    }
    if (uiState.showCreateDialog) {
        FlowCreateDialog(
            name = uiState.createName,
            onNameChange = onCreateNameChange,
            canConfirm = uiState.canCreate,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.flow_delete_title),
            message = stringResource(R.string.flow_delete_message, target.name.ifBlank { target.id }),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 列表体：空态提示或流程图卡片列。
@Composable
private fun FlowListBody(
    flows: List<FlowGraph>,
    onFlowClick: (FlowGraph) -> Unit,
    onMoreClick: (FlowGraph) -> Unit,
) {
    if (flows.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.flow_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = LocalSettingsTabsTopInset.current + Dimens.spacingL, bottom = Dimens.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            flows.forEach { flow ->
                EntityCard(
                    title = flow.name.ifBlank { flow.id },
                    subtitle = stringResource(R.string.flow_row_subtitle, flow.nodes.size, flow.edges.size) +
                        flow.description.toSub(),
                    onClick = { onFlowClick(flow) },
                    onMore = { onMoreClick(flow) },
                )
            }
        }
    }
}

private fun String.toSub(): String = if (isBlank()) "" else " · $this"

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowListPreview() {
    MineChatTheme {
        FlowListContent(
            uiState = FlowListUiState(
                flows = listOf(
                    FlowGraph(id = "f1", name = "资料整理", nodes = List(3) { FlowNode(id = "n$it", name = "节点$it") }),
                ),
            ),
            onFlowClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowListEmptyPreview() {
    MineChatTheme {
        FlowListContent(
            uiState = FlowListUiState(),
            onFlowClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
