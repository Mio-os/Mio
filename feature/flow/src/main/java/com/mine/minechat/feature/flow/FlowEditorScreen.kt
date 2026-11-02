package com.mine.minechat.feature.flow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.FlowNodeType
import com.mine.minechat.feature.flow.component.FlowCanvas
import com.mine.minechat.feature.flow.component.FlowEdgeDialog
import com.mine.minechat.feature.flow.component.FlowNodeDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 流程图编辑页（#65 M4 画布主编辑器；页签结构 = 语音页同款底部公共骨架 [SettingsTabsPage]）：
 *  - **流程图**页签 = 画布（点空白加节点 / 拖卡摆位 / 端口拖线连接 / 点节点配置 / 长按删除 / 点边标签编辑）；
 *  - **设置**页签 = 名称 + 描述。
 * 变更即存（VM 每次 mutate 落库）；表单节点列表已退役（画布取代）。
 */
@Composable
fun FlowEditorScreen(
    flowId: String,
    viewModel: FlowEditorViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(flowId) { viewModel.load(flowId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var nodeTarget by remember { mutableStateOf<FlowNode?>(null) }
    var edgeTarget by remember { mutableStateOf<FlowEdge?>(null) }
    var deleteNode by remember { mutableStateOf<FlowNode?>(null) }
    var deleteEdge by remember { mutableStateOf<FlowEdge?>(null) }

    SettingsTabsPage(
        title = uiState.graph.name.ifBlank { stringResource(R.string.flow_editor_title) },
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.flow_tab_canvas),
            stringResource(R.string.flow_tab_settings),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
        horizontalPadding = true,
    ) { page ->
        when (page) {
            0 -> FlowCanvas(
                graph = uiState.graph,
                tools = uiState.availableTools,
                onNodeTap = { nodeTarget = it },
                onNodeLongPress = { deleteNode = it },
                onEdgeTap = { edgeTarget = it },
                onAddNodeAt = { x, y -> nodeTarget = viewModel.addNodeAt(x, y) },
                onMoveNode = viewModel::moveNode,
                onConnect = viewModel::connect,
            )
            else -> FlowSettingsBody(
                name = uiState.graph.name,
                description = uiState.graph.description,
                onNameChange = viewModel::onNameChange,
                onDescriptionChange = viewModel::onDescriptionChange,
            )
        }
    }

    nodeTarget?.let { target ->
        FlowNodeDialog(
            initial = target,
            tools = uiState.availableTools,
            onDismiss = { nodeTarget = null },
            onConfirm = { viewModel.upsertNode(it); nodeTarget = null },
        )
    }
    edgeTarget?.let { target ->
        FlowEdgeDialog(
            initial = target,
            nodes = uiState.graph.nodes,
            onDismiss = { edgeTarget = null },
            onConfirm = {
                viewModel.removeEdge(target)
                viewModel.upsertEdge(it)
                edgeTarget = null
            },
        )
    }
    deleteNode?.let { n ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.flow_delete_node_title),
            message = stringResource(R.string.flow_delete_node_message, n.name.ifBlank { n.id }),
            onDismiss = { deleteNode = null },
            onConfirm = { viewModel.removeNode(n.id); deleteNode = null },
        )
    }
    deleteEdge?.let { e ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.flow_delete_edge_title),
            message = stringResource(R.string.flow_edge_delete_message),
            onDismiss = { deleteEdge = null },
            onConfirm = { viewModel.removeEdge(e); deleteEdge = null },
        )
    }
}

/** 设置页签：名称 + 描述（标准页签体——verticalScroll + bottom 让位页签条；边距由骨架 horizontalPadding 提供）。 */
@Composable
private fun FlowSettingsBody(
    name: String,
    description: String,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        EditorTextField(label = stringResource(R.string.flow_field_name), value = name, onValueChange = onNameChange)
        EditorTextField(
            label = stringResource(R.string.flow_field_description),
            value = description,
            onValueChange = onDescriptionChange,
            minLines = 3,
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 720)
@Composable
private fun FlowEditorScreenPreview() {
    MineChatTheme {
        FlowCanvas(
            graph = FlowGraph(
                id = "f1", name = "资料整理",
                nodes = listOf(
                    FlowNode(id = "n1", name = "抽取要点", x = 80f, y = 180f),
                    FlowNode(id = "n2", name = "写入记忆", type = FlowNodeType.TOOL, toolName = "memory_write", x = 80f, y = 360f),
                ),
                edges = listOf(
                    FlowEdge(from = FLOW_START, to = "n1"),
                    FlowEdge(from = "n1", to = "n2", kind = com.mine.minechat.core.model.FlowEdgeKind.TAG, tag = "够了"),
                ),
            ),
            tools = emptyList(),
            onNodeTap = {},
            onNodeLongPress = {},
            onEdgeTap = {},
            onAddNodeAt = { _, _ -> },
            onMoveNode = { _, _, _ -> },
            onConnect = { _, _ -> },
        )
    }
}
