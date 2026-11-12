package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R

// 执行模式详情页的两个弹窗（模式二选一 / 流程图选择）。
private enum class RunPickerKind { Mode, Flow }

// 执行模式页内容体（配置盒「执行模式」整页路由的正文）：执行模式（自由/流程，显式切换不从绑定推导）+
// 流程图（软引用，长按解绑）。FLOW 已接入（FlowTurnPort 装配进内核分派层），按绑定流程图逐步执行。
@Composable
internal fun RunModeDetailBody(
    config: SessionConfig?,
    flows: List<FlowGraph>,
    onSelectMode: (RunMode) -> Unit,
    onSelectFlow: (String) -> Unit,
    onClearFlow: () -> Unit,
) {
    var picker by remember { mutableStateOf<RunPickerKind?>(null) }

    val mode = config?.runMode ?: RunMode.DEFAULT
    val unbound = stringResource(R.string.chat_flow_unbound)
    val flowId = config?.flowId?.takeIf { it.isNotBlank() }
    val flowLabel = flowId?.let { id ->
        flows.firstOrNull { it.id == id }?.name?.ifBlank { id }
            ?: stringResource(R.string.chat_flow_dangling)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        BindingBubble(
            title = stringResource(R.string.chat_config_runmode),
            noneText = unbound,
            boundName = stringResource(
                if (mode == RunMode.FLOW) R.string.chat_runmode_flow else R.string.chat_runmode_free,
            ),
            onClick = { picker = RunPickerKind.Mode },
        )
        BindingBubble(
            title = stringResource(R.string.chat_config_flow),
            boundName = flowLabel ?: unbound,
            noneText = unbound,
            onClick = { picker = RunPickerKind.Flow },
            onLongClick = if (flowId != null) onClearFlow else null,
        )
        Text(
            text = stringResource(R.string.chat_runmode_m0_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    when (picker) {
        RunPickerKind.Mode -> RunModePickerDialog(
            current = mode,
            onSelect = { onSelectMode(it); picker = null },
            onDismiss = { picker = null },
        )
        RunPickerKind.Flow -> FlowPickerDialog(
            flows = flows,
            onSelect = { onSelectFlow(it); picker = null },
            onDismiss = { picker = null },
        )
        null -> Unit
    }
}

@Composable
private fun RunModePickerDialog(current: RunMode, onSelect: (RunMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_runmode)) },
        text = {
            Column {
                PickerRow(
                    label = stringResource(R.string.chat_runmode_free),
                    selected = current == RunMode.FREE,
                    onClick = { onSelect(RunMode.FREE) },
                )
                HorizontalDivider()
                PickerRow(
                    label = stringResource(R.string.chat_runmode_flow),
                    selected = current == RunMode.FLOW,
                    onClick = { onSelect(RunMode.FLOW) },
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_flow_cancel)) } },
    )
}

@Composable
private fun FlowPickerDialog(flows: List<FlowGraph>, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_flow)) },
        text = {
            if (flows.isEmpty()) {
                Text(stringResource(R.string.chat_flow_empty_hint), style = MaterialTheme.typography.bodySmall)
            } else {
                Column {
                    flows.forEach { flow ->
                        PickerRow(
                            label = flow.name.ifBlank { flow.id },
                            selected = false,
                            onClick = { onSelect(flow.id) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_flow_cancel)) } },
    )
}

@Composable
private fun PickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingM),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.textColors.link else MaterialTheme.textColors.primary,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun RunModeDetailBodyPreview() {
    MineChatTheme {
        RunModeDetailBody(
            config = SessionConfig(runMode = RunMode.FLOW, flowId = "f1"),
            flows = listOf(FlowGraph(id = "f1", name = "资料整理")),
            onSelectMode = {},
            onSelectFlow = {},
            onClearFlow = {},
        )
    }
}
