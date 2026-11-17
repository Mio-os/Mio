package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.bindingItem
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.feature.chat.R

@Composable
internal fun rememberFlowBindingItem(flowId: String, flows: List<FlowGraph>, onSelect: (String) -> Unit): CardGroupScope.() -> Unit {
    var showPicker by remember { mutableStateOf(false) }
    val flowName = flowId.takeIf { it.isNotBlank() }?.let { id ->
        flows.firstOrNull { it.id == id }?.name?.ifBlank { id } ?: stringResource(R.string.chat_flow_dangling)
    }
    if (showPicker) {
        val dismiss = { showPicker = false }
        val title = stringResource(R.string.chat_config_flow)
        if (flows.isEmpty()) {
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(title) },
                text = { Text(stringResource(R.string.chat_flow_empty_hint)) },
                confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.chat_flow_cancel)) } },
            )
        } else {
            SingleOptionPickerDialog(
                title = title,
                options = flows.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) },
                selectedId = flowId,
                onSelect = onSelect,
                onDismiss = dismiss,
            )
        }
    }
    return {
        bindingItem(
            title = { stringResource(R.string.chat_config_flow) },
            boundName = flowName,
            noneText = { stringResource(R.string.chat_flow_unbound) },
            onClick = { showPicker = true },
            onLongClick = if (flowId.isNotBlank()) ({ onSelect("") }) else null,
            description = { stringResource(R.string.chat_config_flow_desc) },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowBindingRowPreview() {
    MineChatTheme {
        val flow = FlowGraph(id = "f1", name = "资料整理")
        CardGroup(content = rememberFlowBindingItem(flow.id, listOf(flow)) {})
    }
}
