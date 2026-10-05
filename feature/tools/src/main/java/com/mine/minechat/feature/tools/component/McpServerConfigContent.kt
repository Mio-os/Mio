package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.McpServerDetailUiState
import com.mine.minechat.feature.tools.R

/** 传输方式二选的可选项（常量，非调用方状态 ⇒ 不上提为参数）。 */
private val McpTransports = listOf(McpTransport.SSE, McpTransport.HTTP)

/** 配置页：传输方式（SSE / HTTP）+ 名称 + 地址 + 请求头 + 启用 + 长时任务运行 + 保存 + 删除。 */
@Composable
fun McpServerConfigContent(
    uiState: McpServerDetailUiState,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        McpServerConfigForm(
            uiState = uiState,
            onTransportChange = onTransportChange,
            onNameChange = onNameChange,
            onUrlChange = onUrlChange,
            onHeadersChange = onHeadersChange,
            onEnabledChange = onEnabledChange,
            onLongTaskChange = onLongTaskChange,
            onDelete = onDelete,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onSave,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        ) {
            Text(stringResource(R.string.tools_mcp_save))
        }
    }
}

/**
 * 表单主体（可滚区）。单拎出来是因为「表单 + 底部保存」两段合起来会越过单 Composable 60 行软限。
 * 2026-09-26 ④ A批拆包：名称/地址/请求头三个文本框下沉 [McpServerTextFields]（嵌套子件直接
 * emit 父 Column 子项，spacedBy 间距语义不变）。
 */
@Composable
private fun McpServerConfigForm(
    uiState: McpServerDetailUiState,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        SegmentedChoiceRow(
            options = McpTransports,
            selected = uiState.transport,
            onSelect = onTransportChange,
            label = { it.name },
        )
        McpServerTextFields(
            uiState = uiState,
            onNameChange = onNameChange,
            onUrlChange = onUrlChange,
            onHeadersChange = onHeadersChange,
        )
        McpSwitchRow(
            label = stringResource(R.string.tools_mcp_enabled),
            checked = uiState.enabled,
            onCheckedChange = onEnabledChange,
        )
        McpLongTaskRow(checked = uiState.longTask, onCheckedChange = onLongTaskChange)
        TextButton(
            onClick = onDelete,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.tools_mcp_delete),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** 名称 / 地址 / 请求头三个文本框（请求头多行 minLines=3；2026-09-26 ④ A批拆包自 McpServerConfigForm）。 */
@Composable
private fun McpServerTextFields(
    uiState: McpServerDetailUiState,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = uiState.name,
        onValueChange = onNameChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.tools_mcp_name)) },
        singleLine = true,
    )
    OutlinedTextField(
        value = uiState.url,
        onValueChange = onUrlChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.tools_mcp_url)) },
        singleLine = true,
    )
    OutlinedTextField(
        value = uiState.headersJson,
        onValueChange = onHeadersChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.tools_mcp_headers)) },
        minLines = 3,
    )
}

/** 开关行（标签左、开关右）：本文件私有，配置页两处同款。 */
@Composable
private fun McpSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Spacer(Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 「长时任务运行」行：开关 + 一句说明（光看名字猜不出放宽的是哪个 120 秒）。 */
@Composable
private fun McpLongTaskRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        McpSwitchRow(
            label = stringResource(R.string.tools_mcp_long_task),
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
        Text(
            text = stringResource(R.string.tools_mcp_long_task_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}