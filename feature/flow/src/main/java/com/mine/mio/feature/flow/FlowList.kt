package com.mine.mio.feature.flow

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNode
import com.mine.mio.feature.flow.component.FlowActionSheet
import com.mine.mio.feature.flow.component.FlowCreateDialog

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
        loaded = uiState.loaded,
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
    loaded: Boolean,
    onFlowClick: (FlowGraph) -> Unit,
    onMoreClick: (FlowGraph) -> Unit,
) {
    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = loaded,
        isEmpty = flows.isEmpty(),
        emptyText = stringResource(R.string.flow_empty),
        skeleton = {
            com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
                scrollable = true,
                contentPadding = PaddingValues(top = Dimens.spacingL),
            )
        },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = LocalSettingsTabsTopInset.current + Dimens.spacingL,
                bottom = Dimens.segmentTabClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            items(flows, key = { it.id }) { flow ->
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
    MioTheme {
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
    MioTheme {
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
