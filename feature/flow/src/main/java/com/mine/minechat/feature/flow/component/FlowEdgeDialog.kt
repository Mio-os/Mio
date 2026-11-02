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
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R

/**
 * 连线编辑弹窗：起点（START + 节点，终点伪节点不可作出点）/ 终点（节点 + 「最终输出」）双选，
 * 路由标签仅普通边可填——连到最终输出的边恒为无标签终局边（验证器同规则）。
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
    var route by remember { mutableStateOf(initial?.route.orEmpty()) }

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
                    options = buildList {
                        nodes.forEach { add(it.id to it.name.ifBlank { it.id }) }
                        add(FLOW_END to stringResource(R.string.flow_end_label))
                    },
                    selected = to,
                    onSelect = { to = it },
                )
                if (to == FLOW_END) {
                    Section(stringResource(R.string.flow_edge_end_hint))
                } else {
                    EditorTextField(
                        label = stringResource(R.string.flow_edge_field_route),
                        value = route,
                        onValueChange = { route = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = to.isNotBlank() && from != to && !(from == FLOW_START && to == FLOW_END),
                onClick = {
                    onConfirm(
                        FlowEdge(
                            from = from,
                            to = to,
                            route = if (to == FLOW_END) "" else route.trim(),
                        ),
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
