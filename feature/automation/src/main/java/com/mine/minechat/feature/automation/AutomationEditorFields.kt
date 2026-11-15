package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.ExecutionKind

// 新建表单「执行类型 + 范围」区：两型分段（主线程/子代理）+ 范围两档（指定助手/全部）
// + 助手目标弹层（公共件 SingleOptionPickerDialog）。无解释文字。纯 UI，状态由 EditorForm 持有。

@Composable
internal fun ExecutionScopeSection(
    execution: ExecutionKind,
    onExecutionChange: (ExecutionKind) -> Unit,
    anchorType: String,
    onAnchorTypeChange: (String) -> Unit,
    anchorId: String,
    onAnchorIdChange: (String) -> Unit,
    viewModel: AutomationEditorViewModel,
    fixedSession: Boolean = false,
    sessionTitle: String? = null,
    showExecution: Boolean = true,
) {
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    var showAnchorPicker by remember { mutableStateOf(false) }
    val assistantName = assistants.firstOrNull { it.id == anchorId }?.name

    if (showExecution) CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(
            headlineContent = {
                SegmentedChoiceRow(
                    options = listOf(ExecutionKind.DELIVER, ExecutionKind.CHILD),
                    selected = execution,
                    onSelect = onExecutionChange,
                    label = { executionLabel(it) },
                )
            },
        )
    }
    if (fixedSession) {
        SessionAnchorSection(sessionTitle)
        return
    }
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(
            headlineContent = {
                SegmentedChoiceRow(
                    options = listOf("ASSISTANT", "GLOBAL"),
                    selected = anchorType,
                    onSelect = {
                        onAnchorTypeChange(it)
                        if (it == "GLOBAL") onAnchorIdChange("")
                    },
                    label = { scopeLabel(it) },
                )
            },
        )
        if (anchorType == "ASSISTANT") {
            item(
                onClick = { showAnchorPicker = true },
                headlineContent = { Text(stringResource(R.string.automation_anchor_assistant_label)) },
                supportingContent = {
                    Text(
                        anchorId.takeIf { it.isNotBlank() }?.let { assistantName ?: it }
                            ?: stringResource(R.string.automation_anchor_unpicked),
                    )
                },
            )
        }
    }
    if (showAnchorPicker) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.automation_anchor_assistant_label),
            options = assistants.map { OptionPickerItem(it.id, it.name) }
                .ifEmpty { listOf(OptionPickerItem("", stringResource(R.string.automation_assistant_empty))) },
            selectedId = anchorId,
            onSelect = onAnchorIdChange,
            onDismiss = { showAnchorPicker = false },
        )
    }
}
