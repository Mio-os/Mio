package com.mine.minechat.feature.automation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.model.ExecutionKind

// 编辑器「执行类型 + 范围」区：类型两型切换（主线程/子代理）+ 范围三档（指定会话/指定助手/全部）
// + 锚选择弹层。纯 UI，状态由 EditorForm 持有。

@Composable
internal fun ExecutionScopeSection(
    execution: ExecutionKind,
    onExecutionChange: (ExecutionKind) -> Unit,
    anchorType: String,
    onAnchorTypeChange: (String) -> Unit,
    anchorId: String,
    onAnchorIdChange: (String) -> Unit,
    viewModel: AutomationEditorViewModel,
) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    var showAnchorPicker by remember { mutableStateOf(false) }
    val sessionName = sessions.firstOrNull { it.id == anchorId }?.title
    val assistantName = assistants.firstOrNull { it.id == anchorId }?.name

    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        // 两型并列选择（与范围区同一选择语言：点行/拨开关等效）
        item(
            onClick = { onExecutionChange(ExecutionKind.DELIVER) },
            headlineContent = { Text(stringResource(R.string.automation_execution_deliver)) },
            supportingContent = { Text(stringResource(R.string.automation_execution_deliver_desc)) },
            trailingContent = {
                Switch(checked = execution == ExecutionKind.DELIVER, onCheckedChange = { if (it) onExecutionChange(ExecutionKind.DELIVER) })
            },
        )
        item(
            onClick = { onExecutionChange(ExecutionKind.CHILD) },
            headlineContent = { Text(stringResource(R.string.automation_execution_child)) },
            supportingContent = { Text(stringResource(R.string.automation_execution_child_desc)) },
            trailingContent = {
                Switch(checked = execution == ExecutionKind.CHILD, onCheckedChange = { if (it) onExecutionChange(ExecutionKind.CHILD) })
            },
        )
    }
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(
            onClick = { onAnchorTypeChange("SESSION") },
            headlineContent = { Text(stringResource(R.string.automation_scope_session)) },
            supportingContent = { Text(stringResource(R.string.automation_scope_session_desc)) },
            trailingContent = { Switch(checked = anchorType == "SESSION", onCheckedChange = { if (it) onAnchorTypeChange("SESSION") }) },
        )
        item(
            onClick = { onAnchorTypeChange("ASSISTANT") },
            headlineContent = { Text(stringResource(R.string.automation_scope_assistant)) },
            supportingContent = { Text(stringResource(R.string.automation_scope_assistant_desc)) },
            trailingContent = { Switch(checked = anchorType == "ASSISTANT", onCheckedChange = { if (it) onAnchorTypeChange("ASSISTANT") }) },
        )
        item(
            onClick = { onAnchorTypeChange("GLOBAL") },
            headlineContent = { Text(stringResource(R.string.automation_scope_global)) },
            supportingContent = { Text(stringResource(R.string.automation_scope_global_desc)) },
            trailingContent = { Switch(checked = anchorType == "GLOBAL", onCheckedChange = { if (it) onAnchorTypeChange("GLOBAL") }) },
        )
        when (anchorType) {
            "SESSION" -> item(
                onClick = { showAnchorPicker = true },
                headlineContent = { Text(stringResource(R.string.automation_anchor_session_label)) },
                supportingContent = {
                    Text(
                        anchorId.takeIf { it.isNotBlank() }?.let { sessionName ?: it }
                            ?: stringResource(R.string.automation_anchor_unpicked),
                    )
                },
            )
            "ASSISTANT" -> item(
                onClick = { showAnchorPicker = true },
                headlineContent = { Text(stringResource(R.string.automation_anchor_assistant_label)) },
                supportingContent = {
                    Text(
                        anchorId.takeIf { it.isNotBlank() }?.let { assistantName ?: it }
                            ?: stringResource(R.string.automation_anchor_unpicked),
                    )
                },
            )
            else -> Unit
        }
    }
    if (showAnchorPicker) {
        when (anchorType) {
            "SESSION" -> OptionPicker(
                titleRes = R.string.automation_anchor_session_label,
                options = sessions.map { it.id to it.title.ifBlank { "（未命名会话）" } },
                selectedId = anchorId,
                onSelect = { onAnchorIdChange(it); showAnchorPicker = false },
                onDismiss = { showAnchorPicker = false },
            )
            "ASSISTANT" -> OptionPicker(
                titleRes = R.string.automation_anchor_assistant_label,
                options = assistants.map { it.id to it.name },
                selectedId = anchorId,
                onSelect = { onAnchorIdChange(it); showAnchorPicker = false },
                onDismiss = { showAnchorPicker = false },
            )
            else -> Unit
        }
    }
}

// 通用选项弹层（id + 显示名；选中打勾）
@Composable
internal fun OptionPicker(
    titleRes: Int,
    options: List<Pair<String, String>>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column {
                options.forEach { (id, name) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        trailingContent = { if (id == selectedId) Text("✓") },
                        modifier = Modifier.clickable { onSelect(id) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}
