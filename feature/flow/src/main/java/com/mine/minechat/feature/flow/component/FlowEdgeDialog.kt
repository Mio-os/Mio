package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowEdgeKind
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R

/**
 * 连线编辑弹窗（新建传 [initial] = null）：起点（START 或节点）/ 终点（节点）/
 * 边类型（无条件 / 按标签 / 默认兜底）+ 匹配标签。M0 表单式；环与路由完备性验证住 M1 执行器。
 */
@Composable
fun FlowEdgeDialog(
    initial: FlowEdge?,
    nodes: List<FlowNode>,
    onDismiss: () -> Unit,
    onConfirm: (FlowEdge) -> Unit,
) {
    var from by remember { mutableStateOf(initial?.from ?: FLOW_START) }
    var to by remember { mutableStateOf(initial?.to ?: nodes.firstOrNull()?.id.orEmpty()) }
    var kind by remember { mutableStateOf(initial?.kind ?: FlowEdgeKind.UNCONDITIONAL) }
    var tag by remember { mutableStateOf(initial?.tag.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flow_edge_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                Section(stringResource(R.string.flow_edge_from))
                ChipRow(
                    options = buildList {
                        add(FLOW_START to stringResource(R.string.flow_start_label))
                        nodes.forEach { add(it.id to it.name.ifBlank { it.id }) }
                    },
                    selected = from,
                    onSelect = { from = it },
                )
                Section(stringResource(R.string.flow_edge_to))
                ChipRow(
                    options = nodes.map { it.id to it.name.ifBlank { it.id } },
                    selected = to,
                    onSelect = { to = it },
                )
                ChipRow(
                    options = FlowEdgeKind.entries.map { it to kindLabel(it) },
                    selected = kind,
                    onSelect = { kind = it },
                )
                if (kind == FlowEdgeKind.TAG) {
                    EditorTextField(
                        label = stringResource(R.string.flow_edge_field_tag),
                        value = tag,
                        onValueChange = { tag = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = to.isNotBlank() && from != to && (kind != FlowEdgeKind.TAG || tag.isNotBlank()),
                onClick = {
                    onConfirm(
                        FlowEdge(
                            from = from,
                            to = to,
                            kind = kind,
                            tag = if (kind == FlowEdgeKind.TAG) tag.trim() else "",
                        )
                    )
                },
            ) { Text(stringResource(R.string.flow_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } },
    )
}

@Composable
private fun Section(text: String) {
    Text(text = text, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
}

@Composable
private fun kindLabel(kind: FlowEdgeKind): String = when (kind) {
    FlowEdgeKind.UNCONDITIONAL -> stringResource(R.string.flow_edge_kind_unconditional)
    FlowEdgeKind.TAG -> stringResource(R.string.flow_edge_kind_tag)
    FlowEdgeKind.DEFAULT -> stringResource(R.string.flow_edge_kind_default)
}

@Preview(showBackground = true)
@Composable
private fun FlowEdgeDialogPreview() {
    MineChatTheme {
        FlowEdgeDialog(
            initial = null,
            nodes = listOf(FlowNode(id = "n1", name = "抽取要点")),
            onDismiss = {},
            onConfirm = {},
        )
    }
}
