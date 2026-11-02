package com.mine.minechat.feature.flow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.component.FlowCreateDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 流程图列表页（薄壳）：设置›功能配置›流程图。右上加号 → 起名新建；卡片三点 → 删除确认。
 * UI 在 [FlowListScreenContent]（纯渲染可 Preview）。
 */
@Composable
fun FlowListScreen(
    viewModel: FlowListViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFlowClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    FlowListScreenContent(
        uiState = uiState,
        onBack = onBack,
        onFlowClick = onFlowClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

@Composable
internal fun FlowListScreenContent(
    uiState: FlowListUiState,
    onBack: () -> Unit,
    onFlowClick: (String) -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (FlowGraph) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.flow_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.flow_create_title))
            }
        },
        contentScrollable = uiState.flows.isNotEmpty(),
    ) {
        if (uiState.flows.isEmpty()) {
            EmptyStateHint(text = stringResource(R.string.flow_empty))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                uiState.flows.forEach { flow ->
                    FlowRow(flow = flow, onClick = { onFlowClick(flow.id) }, onDelete = { onDeleteRequest(flow) })
                }
            }
        }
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

@Composable
private fun FlowRow(flow: FlowGraph, onClick: () -> Unit, onDelete: () -> Unit) {
    EntityCard(
        title = flow.name.ifBlank { flow.id },
        subtitle = stringResource(
            R.string.flow_row_subtitle,
            flow.nodes.size,
            flow.edges.size,
        ) + flow.description.toSub(),
        onMore = onDelete,
        onClick = onClick,
    )
}

private fun String.toSub(): String = if (isBlank()) "" else " · $this"

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowListScreenPreview() {
    MineChatTheme {
        FlowListScreenContent(
            uiState = FlowListUiState(
                flows = listOf(
                    FlowGraph(id = "f1", name = "资料整理", nodes = List(3) { FlowNode(id = "n$it", name = "节点$it") }),
                ),
                deleteTarget = null,
            ),
            onBack = {},
            onFlowClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
