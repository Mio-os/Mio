package com.mine.minechat.feature.flow

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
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
import com.mine.minechat.feature.flow.component.FlowCanvas
import com.mine.minechat.feature.flow.component.FlowEdgeDialog
import com.mine.minechat.feature.flow.component.FlowNodeDialog
import org.koin.androidx.compose.koinViewModel

// 流程图编辑页：流程图页签 = 画布编辑（左右全出血），设置页签 = 名称 + 描述；变更即存。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun FlowEditorScreen(
    flowId: String,
    fallback: FlowGraph? = null,
    viewModel: FlowEditorViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(flowId) { viewModel.load(flowId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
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
    ) { page ->
        when (page) {
            0 -> FlowCanvas(
                graph = uiState.graph,
                onNodeTap = { nodeTarget = it },
                onNodeLongPress = { deleteNode = it },
                onEdgeTap = { edgeTarget = it },
                onAddNodeAt = { x, y -> nodeTarget = viewModel.addNodeAt(x, y) },
                onMoveNode = viewModel::moveNode,
                onMoveStart = viewModel::moveStart,
                onMoveEnd = viewModel::moveEnd,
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
            presets = presets,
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

// 设置页签：名称 + 描述表单（骨架无框，水平边距自管）。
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
            .padding(horizontal = Dimens.pageSideInset)
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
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
                    FlowNode(id = "n1", name = "抽取要点", x = 80f, y = 180f, presetId = "p1"),
                    FlowNode(id = "n2", name = "终答", x = 80f, y = 360f, history = com.mine.minechat.core.model.FlowHistory.FULL),
                ),
                edges = listOf(
                    FlowEdge(from = FLOW_START, to = "n1"),
                    FlowEdge(from = "n1", to = "n2"),
                ),
            ),
            onNodeTap = {},
            onNodeLongPress = {},
            onEdgeTap = {},
            onAddNodeAt = { _, _ -> },
            onMoveNode = { _, _, _ -> },
            onMoveStart = { _, _ -> },
            onMoveEnd = { _, _ -> },
            onConnect = { _, _ -> },
        )
    }
}
