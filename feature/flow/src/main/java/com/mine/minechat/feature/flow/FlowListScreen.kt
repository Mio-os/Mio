package com.mine.minechat.feature.flow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.component.FlowActionSheet
import com.mine.minechat.feature.flow.component.FlowCreateDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 流程图列表页（薄壳）：设置›功能配置›流程图。右上加号 → 起名新建；
 * 卡片三点 → 动作弹层（公共 EntityActionSheet）→ 删除 → 确认弹窗（知识库同款三段式）。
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
    // 三点动作弹层目标（知识库同款：三点 → 弹层 → 删除才进确认）
    var menuFor by remember { mutableStateOf<FlowGraph?>(null) }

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
        FlowListBody(
            flows = uiState.flows,
            onFlowClick = onFlowClick,
            onMoreClick = { menuFor = it },
        )
    }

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

/** 列表体：空态 EmptyStateHint 双轴居中（骨架 contentScrollable 已随空态关滚动）/ 流程图卡片列。 */
@Composable
private fun FlowListBody(
    flows: List<FlowGraph>,
    onFlowClick: (String) -> Unit,
    onMoreClick: (FlowGraph) -> Unit,
) {
    if (flows.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.flow_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            flows.forEach { flow ->
                EntityCard(
                    title = flow.name.ifBlank { flow.id },
                    subtitle = stringResource(R.string.flow_row_subtitle, flow.nodes.size, flow.edges.size) +
                        flow.description.toSub(),
                    onClick = { onFlowClick(flow.id) },
                    onMore = { onMoreClick(flow) },
                )
            }
        }
    }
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

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowListScreenEmptyPreview() {
    MineChatTheme {
        FlowListScreenContent(
            uiState = FlowListUiState(),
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
