package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.TavernPreset

@Composable
internal fun AutomationTaskForm(
    task: AutomationTask,
    name: String,
    triggers: TriggerFormState,
    models: List<ModelInfo>,
    presets: List<TavernPreset>,
    assistants: List<Assistant>,
    sessions: List<ChatSession>,
    onName: (String) -> Unit,
    onTrigger: (TriggerFormState, TriggerKind) -> Unit,
    onChange: ((AutomationTask) -> AutomationTask) -> Unit,
    onOpenTools: () -> Unit,
    fixedSessionTitle: String? = null,
    executionSelected: Boolean = true,
    onExecutionSelected: () -> Unit = {},
    onOpenBindings: (() -> Unit)? = null,
    feedback: @Composable () -> Unit = {},
) {
    var choosingPreset by remember { mutableStateOf(false) }
    val presetId = task.presetId.takeUnless { task.presetBindingRequired }.orEmpty()
    val preset = presets.firstOrNull { it.id == presetId }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL), modifier = Modifier.padding(bottom = Dimens.spacingL)) {
        EditorTextField(label = stringResource(R.string.automation_title_label), value = name, onValueChange = onName, maxLines = 1)
        TriggerSections(triggers, onTrigger, task.enabled)
        ExecutionSection(
            task,
            executionSelected,
            { execution ->
                onExecutionSelected()
                onChange { if (it.execution == execution) it else it.copy(execution = execution, returnResult = false) }
            },
            { position -> onChange { it.copy(position = position) } },
            { returnResult -> onChange { it.copy(returnResult = returnResult) } },
        )
        ScopeSection(task, assistants, sessions, fixedSessionTitle) { type, id ->
            onChange { it.copy(anchorType = type, anchorId = id) }
        }
        ConfigSection(
            task, models, models.firstOrNull { it.id == task.modelId }?.displayName, preset?.name,
            { modelId -> onChange { it.copy(modelId = modelId) } }, { choosingPreset = true }, onOpenTools, onOpenBindings,
        )
        feedback()
        PlainToggleRow(
            label = stringResource(R.string.automation_enabled),
            checked = task.enabled,
            onCheckedChange = { enabled -> onChange { it.copy(enabled = enabled) } },
        )
    }
    if (choosingPreset) {
        AutomationPresetPicker(presets, presetId, { id -> onChange { it.copy(presetId = id, presetBindingRequired = false) } }) {
            choosingPreset = false
        }
    }
}

@Composable
private fun ScopeSection(
    task: AutomationTask,
    assistants: List<Assistant>,
    sessions: List<ChatSession>,
    fixedSessionTitle: String?,
    onChange: (String, String) -> Unit,
) {
    if (fixedSessionTitle != null) {
        SessionAnchorSection(fixedSessionTitle)
        return
    }
    var choosingType by remember { mutableStateOf<String?>(null) }
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(headlineContent = {
            SegmentedChoiceRow(
                options = listOf("GLOBAL", "ASSISTANT", "SESSION"),
                selected = task.anchorType,
                onSelect = { type ->
                    if (type == "GLOBAL") onChange(type, "") else choosingType = type
                },
                label = { scopeLabel(it) },
            )
        })
        if (task.anchorType == "SESSION" || task.anchorType == "ASSISTANT") {
            val isSession = task.anchorType == "SESSION"
            val name = if (isSession) sessions.firstOrNull { it.id == task.anchorId }?.title
                else assistants.firstOrNull { it.id == task.anchorId }?.name
            item(
                onClick = { choosingType = task.anchorType },
                headlineContent = { Text(scopeTargetLabel(task.anchorType)) },
                supportingContent = { Text(name ?: task.anchorId.ifBlank { stringResource(R.string.automation_anchor_unpicked) }) },
            )
        }
    }
    choosingType?.let { type ->
        val options = if (type == "SESSION") sessions.map { OptionPickerItem(it.id, it.title) }
            else assistants.map { OptionPickerItem(it.id, it.name) }
        SingleOptionPickerDialog(
            title = scopeTargetLabel(type),
            options = options,
            selectedId = task.anchorId.takeIf { task.anchorType == type }.orEmpty(),
            onSelect = { onChange(type, it) },
            onDismiss = { choosingType = null },
        )
    }
}

@Composable
private fun scopeTargetLabel(type: String) =
    stringResource(if (type == "SESSION") R.string.automation_scope_session else R.string.automation_anchor_assistant_label)

@Preview
@Composable
private fun AutomationTaskFormPreview() {
    MineChatTheme {
        AutomationTaskForm(
            task = AutomationTask("", "", anchorType = "", anchorId = ""),
            name = "", triggers = TriggerFormState(), models = emptyList(), presets = emptyList(),
            assistants = emptyList(), sessions = emptyList(), onName = {}, onTrigger = { _, _ -> },
            onChange = {}, onOpenTools = {}, executionSelected = false,
        )
    }
}
