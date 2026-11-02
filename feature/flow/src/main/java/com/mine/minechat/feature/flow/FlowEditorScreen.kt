package com.mine.minechat.feature.flow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.feature.flow.component.FlowEdgeDialog
import com.mine.minechat.feature.flow.component.FlowNodeDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 流程图编辑页（#65 M0 表单编辑器；画布 = M4 可选）。
 * 变更即存（VM 每次 mutate 落库）；节点/连线编辑走弹窗；删除走确认弹窗。
 */
@Composable
fun FlowEditorScreen(
    flowId: String,
    viewModel: FlowEditorViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(flowId) { viewModel.load(flowId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var nodeTarget by remember { mutableStateOf<FlowNode?>(null) }
    var showAddNode by remember { mutableStateOf(false) }
    var edgeTarget by remember { mutableStateOf<FlowEdge?>(null) }
    var showAddEdge by remember { mutableStateOf(false) }
    var deleteNode by remember { mutableStateOf<FlowNode?>(null) }
    var deleteEdge by remember { mutableStateOf<FlowEdge?>(null) }

    FlowEditorContent(
        uiState = uiState,
        onBack = onBack,
        onNameChange = viewModel::onNameChange,
        onDescriptionChange = viewModel::onDescriptionChange,
        onNodeClick = { nodeTarget = it },
        onAddNode = { showAddNode = true },
        onNodeDelete = { deleteNode = it },
        onEdgeClick = { edgeTarget = it },
        onAddEdge = { showAddEdge = true },
        onEdgeDelete = { deleteEdge = it },
    )

    val allNodes = uiState.graph.nodes
    when {
        nodeTarget != null -> FlowNodeDialog(
            initial = nodeTarget!!,
            tools = uiState.availableTools,
            onDismiss = { nodeTarget = null },
            onConfirm = { viewModel.upsertNode(it); nodeTarget = null },
        )
        showAddNode -> FlowNodeDialog(
            initial = null,
            tools = uiState.availableTools,
            onDismiss = { showAddNode = false },
            onConfirm = { viewModel.upsertNode(it); showAddNode = false },
        )
    }
    when {
        edgeTarget != null -> FlowEdgeDialog(
            initial = edgeTarget!!,
            nodes = allNodes,
            onDismiss = { edgeTarget = null },
            onConfirm = { viewModel.removeEdge(edgeTarget!!); viewModel.upsertEdge(it); edgeTarget = null },
        )
        showAddEdge -> FlowEdgeDialog(
            initial = null,
            nodes = allNodes,
            onDismiss = { showAddEdge = false },
            onConfirm = { viewModel.upsertEdge(it); showAddEdge = false },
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
            message = edgeLabel(e, uiState.graph.nodes),
            onDismiss = { deleteEdge = null },
            onConfirm = { viewModel.removeEdge(e); deleteEdge = null },
        )
    }
}

@Composable
internal fun FlowEditorContent(
    uiState: FlowEditorUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onNodeClick: (FlowNode) -> Unit,
    onAddNode: () -> Unit,
    onNodeDelete: (FlowNode) -> Unit,
    onEdgeClick: (FlowEdge) -> Unit,
    onAddEdge: () -> Unit,
    onEdgeDelete: (FlowEdge) -> Unit,
) {
    SettingsPage(
        title = uiState.graph.name.ifBlank { stringResource(R.string.flow_editor_title) },
        onBack = onBack,
        topBarActions = {},
    ) {
        EditorTextField(label = stringResource(R.string.flow_field_name), value = uiState.graph.name, onValueChange = onNameChange)
        EditorTextField(
            label = stringResource(R.string.flow_field_description),
            value = uiState.graph.description,
            onValueChange = onDescriptionChange,
            minLines = 2,
        )
        SectionLabel(stringResource(R.string.flow_section_nodes))
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            uiState.graph.nodes.forEach { node ->
                EntityCard(
                    title = node.name.ifBlank { node.id },
                    subtitle = nodeSubtitle(node, uiState.availableTools),
                    onClick = { onNodeClick(node) },
                    trailing = { DeleteIconButton { onNodeDelete(node) } },
                )
            }
            AddRow(stringResource(R.string.flow_add_node), onAddNode)
        }
        SectionLabel(stringResource(R.string.flow_section_edges))
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            uiState.graph.edges.forEach { edge ->
                EntityCard(
                    title = edgeLabel(edge, uiState.graph.nodes),
                    subtitle = edgeSubtitle(edge),
                    onClick = { onEdgeClick(edge) },
                    trailing = { DeleteIconButton { onEdgeDelete(edge) } },
                )
            }
            AddRow(stringResource(R.string.flow_add_edge), onAddEdge)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun DeleteIconButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(imageVector = AppIcons.Settings_Delete, contentDescription = stringResource(R.string.flow_delete))
    }
}

@Composable
private fun AddRow(label: String, onClick: () -> Unit) {
    EntityCard(title = label, onClick = onClick, leading = {
        Icon(
            imageVector = AppIcons.Add,
            contentDescription = label,
            modifier = Modifier.size(24.dp),
        )
    })
}

@Composable
internal fun nodeSubtitle(node: FlowNode, tools: List<com.mine.minechat.core.model.ToolDefinition>): String {
    val base = when (node.type) {
        com.mine.minechat.core.model.FlowNodeType.LLM -> stringResource(R.string.flow_node_llm) + " · " +
            when (node.historyStrategy) {
                com.mine.minechat.core.model.FlowHistoryStrategy.RECENT ->
                    stringResource(R.string.flow_history_recent, node.recentTurns)
                com.mine.minechat.core.model.FlowHistoryStrategy.FULL -> stringResource(R.string.flow_history_full)
                else -> stringResource(R.string.flow_history_none)
            }
        com.mine.minechat.core.model.FlowNodeType.TOOL -> {
            val missing = node.toolName.isNotBlank() && tools.none { it.name == node.toolName }
            stringResource(R.string.flow_node_tool) + node.toolName.toSub() +
                if (missing) stringResource(R.string.flow_tool_missing_tag) else ""
        }
    }
    return base
}

/** 边标签：`起点（用户输入） → 节点名`；坏 id 原样回显（可见即诊断）。 */
@Composable
internal fun edgeLabel(edge: FlowEdge, nodes: List<FlowNode>): String {
    val from = edge.from.asDisplay(nodes)
    val to = edge.to.asDisplay(nodes)
    return "$from → $to"
}

@Composable
private fun edgeSubtitle(edge: FlowEdge): String = when (edge.kind) {
    com.mine.minechat.core.model.FlowEdgeKind.TAG -> stringResource(R.string.flow_edge_kind_tag) + "「${edge.tag}」"
    com.mine.minechat.core.model.FlowEdgeKind.DEFAULT -> stringResource(R.string.flow_edge_kind_default)
    else -> stringResource(R.string.flow_edge_kind_unconditional)
}

@Composable
internal fun String.asDisplay(nodes: List<FlowNode>): String =
    if (this == FLOW_START) stringResource(R.string.flow_start_label)
    else nodes.firstOrNull { it.id == this }?.name?.ifBlank { this } ?: this

private fun String.toSub(): String = if (isBlank()) "" else " · $this"

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowEditorContentPreview() {
    MineChatTheme {
        val graph = FlowGraph(
            id = "f1", name = "资料整理",
            nodes = listOf(
                FlowNode(id = "n1", name = "抽取要点"),
                FlowNode(id = "n2", name = "写入记忆", type = com.mine.minechat.core.model.FlowNodeType.TOOL, toolName = "memory_write"),
            ),
            edges = listOf(FlowEdge(from = FLOW_START, to = "n1"), FlowEdge(from = "n1", to = "n2")),
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Dimens.spacingL)) {
            FlowEditorContent(
                uiState = FlowEditorUiState(graph = graph, loaded = true),
                onBack = {}, onNameChange = {}, onDescriptionChange = {},
                onNodeClick = {}, onAddNode = {}, onNodeDelete = {},
                onEdgeClick = {}, onAddEdge = {}, onEdgeDelete = {},
            )
        }
    }
}
