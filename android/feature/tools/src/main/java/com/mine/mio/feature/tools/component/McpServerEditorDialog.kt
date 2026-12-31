package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.feature.tools.MCP_URL_LABEL
import com.mine.mio.feature.tools.R
import com.mine.mio.feature.tools.mcpSingleLine
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.mioSpacing

// 服务器新建/编辑弹窗：传输方式二选一（HTTP / SSE）+ 名称 + 地址（实时 URL 校验）+ 启用开关；编辑态可携删除按钮。
@Composable
internal fun McpServerEditorDialog(
    initial: McpServer,
    isCreate: Boolean,
    saving: Boolean = false,
    saveError: String? = null,
    onClearSaveError: () -> Unit = {},
    onSave: (McpServer) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var transport by remember(initial.id) { mutableStateOf(initial.transport) }
    var url by remember(initial.id) { mutableStateOf(initial.url) }
    var enabled by remember(initial.id) { mutableStateOf(initial.enabled) }
    var urlTouched by remember(initial.id) { mutableStateOf(initial.url.isNotEmpty()) }

    val urlValidationError = if (transport != McpTransport.STDIO) {
        validateHttpUrl(url, MCP_URL_LABEL)
    } else {
        null
    }
    val displayedUrlError = if (urlTouched || url.isNotEmpty()) urlValidationError else null
    val canSave = !saving && name.isNotBlank() && urlValidationError == null

    MioAlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Text(stringResource(if (isCreate) R.string.tools_mcp_create_title else R.string.tools_mcp_editor_title))
        },
        text = {
            McpEditorFields(
                name = name,
                onNameChange = {
                    name = it.mcpSingleLine()
                    onClearSaveError()
                },
                transport = transport,
                onTransportChange = {
                    transport = it
                    onClearSaveError()
                },
                url = url,
                onUrlChange = {
                    url = it.mcpSingleLine()
                    urlTouched = true
                    onClearSaveError()
                },
                urlError = displayedUrlError,
                enabled = enabled,
                onEnabledChange = {
                    enabled = it
                    onClearSaveError()
                },
                saving = saving,
                saveError = saveError,
            )
        },
        confirmButton = {
            McpEditorConfirmButton(
                initial = initial,
                name = name,
                transport = transport,
                url = url,
                enabled = enabled,
                canSave = canSave,
                onSave = onSave,
            )
        },
        dismissButton = {
            McpEditorDismissButtons(
                saving = saving,
                onDelete = onDelete,
                onDismiss = onDismiss,
            )
        },
    )
}

// 弹窗表单区：传输方式二选一 + 名称 + 地址（带内联错误）+ 启用开关行 + 后端保存错误。
@Composable
private fun McpEditorFields(
    name: String,
    onNameChange: (String) -> Unit,
    transport: McpTransport,
    onTransportChange: (McpTransport) -> Unit,
    url: String,
    onUrlChange: (String) -> Unit,
    urlError: String?,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    saving: Boolean,
    saveError: String?,
) {
    val transports = listOf(McpTransport.HTTP, McpTransport.SSE)
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l)) {
        SegmentedChoiceRow(
            options = transports,
            selected = transport,
            onSelect = onTransportChange,
            selectable = { !saving },
            label = { it.name },
        )
        EditorTextField(
            label = stringResource(R.string.tools_mcp_name),
            value = name,
            onValueChange = onNameChange,
            enabled = !saving,
        )
        EditorTextField(
            label = stringResource(R.string.tools_mcp_url),
            value = url,
            onValueChange = onUrlChange,
            enabled = !saving,
            keyboardType = KeyboardType.Uri,
            isError = urlError != null,
            supportingText = urlError,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.tools_mcp_enabled))
            Spacer(Modifier.weight(1f))
            MioSwitch(checked = enabled, onCheckedChange = onEnabledChange, enabled = !saving)
        }
        if (!saveError.isNullOrBlank()) {
            Text(
                text = saveError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }
    }
}

// 确认钮：草稿 trim 后合入 initial 快照回传；名称空白、URL 非法或保存中置灰。
@Composable
private fun McpEditorConfirmButton(
    initial: McpServer,
    name: String,
    transport: McpTransport,
    url: String,
    enabled: Boolean,
    canSave: Boolean,
    onSave: (McpServer) -> Unit,
) {
    MioTextButton(
        onClick = {
            if (!canSave) return@MioTextButton
            onSave(
                initial.copy(
                    name = name.trim(),
                    transport = transport,
                    url = url.trim(),
                    enabled = enabled,
                ),
            )
        },
        enabled = canSave,
    ) {
        Text(stringResource(R.string.tools_mcp_save))
    }
}

// 取消 / 删除钮排：删除仅编辑态（onDelete 非空）出现，error 色。
@Composable
private fun McpEditorDismissButtons(
    saving: Boolean,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        if (onDelete != null) {
            MioTextButton(onClick = onDelete, enabled = !saving) {
                Text(
                    text = stringResource(R.string.tools_mcp_delete),
                    color = MaterialTheme.textColors.danger,
                )
            }
        }
        MioTextButton(onClick = onDismiss, enabled = !saving) {
            Text(stringResource(R.string.tools_mcp_cancel))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServerEditorDialogPreview() {
    MioTheme {
        McpServerEditorDialog(
            initial = McpServer("1", "文件系统", McpTransport.SSE, url = "https://mcp.example.com/sse"),
            isCreate = true,
            onSave = {},
            onDelete = null,
            onDismiss = {},
        )
    }
}
