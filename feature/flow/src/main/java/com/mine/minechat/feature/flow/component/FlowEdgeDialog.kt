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
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R

/**
 * 连线编辑弹窗（D13 后纯顺序边——起点/终点双选；路由标签/边类型已删，防自环守卫保留）。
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
                    options = nodes.map { it.id to it.name.ifBlank { it.id } },
                    selected = to,
                    onSelect = { to = it },
                )
                EditorTextField(
                    label = stringResource(R.string.flow_edge_field_route),
                    value = route,
                    onValueChange = { route = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = to.isNotBlank() && from != to,
                onClick = { onConfirm(FlowEdge(from = from, to = to, route = route.trim())) },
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
