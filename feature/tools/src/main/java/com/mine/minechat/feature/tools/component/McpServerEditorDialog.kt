package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.R

/**
 * 服务器新建/编辑弹窗：传输方式二选一（SSE / HTTP）+ 名称 + 地址 + 启用开关；编辑态可携删除按钮。
 * 2026-09-26 ④ A批拆包：草稿四态留守主件（确认钮构造保存快照要读），AlertDialog 三内容块
 * 各自内聚为私有子件——表单 [McpEditorFields] / 确认钮 [McpEditorConfirmButton] / 取消删除钮排 [McpEditorDismissButtons]。
 */
@Composable
internal fun McpServerEditorDialog(
    initial: McpServer,
    isCreate: Boolean,
    onSave: (McpServer) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var transport by remember { mutableStateOf(initial.transport) }
    var url by remember { mutableStateOf(initial.url) }
    var enabled by remember { mutableStateOf(initial.enabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (isCreate) R.string.tools_mcp_create_title else R.string.tools_mcp_editor_title))
        },
        text = {
            McpEditorFields(
                name = name,
                onNameChange = { name = it },
                transport = transport,
                onTransportChange = { transport = it },
                url = url,
                onUrlChange = { url = it },
                enabled = enabled,
                onEnabledChange = { enabled = it },
            )
        },
        confirmButton = {
            McpEditorConfirmButton(
                initial = initial,
                name = name,
                transport = transport,
                url = url,
                enabled = enabled,
                onSave = onSave,
            )
        },
        dismissButton = {
            McpEditorDismissButtons(
                onDelete = onDelete,
                onDismiss = onDismiss,
            )
        },
    )
}

/** 弹窗表单区：传输方式二选一 + 名称 + 地址 + 启用开关行。 */
@Composable
private fun McpEditorFields(
    name: String,
    onNameChange: (String) -> Unit,
    transport: McpTransport,
    onTransportChange: (McpTransport) -> Unit,
    url: String,
    onUrlChange: (String) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    val transports = listOf(McpTransport.SSE, McpTransport.HTTP)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        SegmentedChoiceRow(
            options = transports,
            selected = transport,
            onSelect = onTransportChange,
            label = { it.name },
        )
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.tools_mcp_name)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.tools_mcp_url)) },
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.tools_mcp_enabled))
            Spacer(Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
    }
}

/** 确认钮：草稿 trim 后合入 initial 快照回传；名称空白置灰。 */
@Composable
private fun McpEditorConfirmButton(
    initial: McpServer,
    name: String,
    transport: McpTransport,
    url: String,
    enabled: Boolean,
    onSave: (McpServer) -> Unit,
) {
    TextButton(
        onClick = {
            onSave(
                initial.copy(
                    name = name.trim(),
                    transport = transport,
                    url = url.trim(),
                    enabled = enabled,
                )
            )
        },
        enabled = name.isNotBlank(),
    ) {
        Text(stringResource(R.string.tools_mcp_save))
    }
}

/** 取消 / 删除钮排：删除仅编辑态（onDelete 非空）出现，error 色。 */
@Composable
private fun McpEditorDismissButtons(
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (onDelete != null) {
            TextButton(onClick = onDelete) {
                Text(
                    text = stringResource(R.string.tools_mcp_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.tools_mcp_cancel))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServerEditorDialogPreview() {
    MineChatTheme {
        McpServerEditorDialog(
            initial = McpServer("1", "文件系统", McpTransport.SSE, url = "https://mcp.example.com/sse"),
            isCreate = true,
            onSave = {},
            onDelete = null,
            onDismiss = {},
        )
    }
}
