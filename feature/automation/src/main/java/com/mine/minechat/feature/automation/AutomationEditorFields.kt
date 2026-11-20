package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.automation.component.AutomationScopeSection
import com.mine.minechat.feature.automation.component.ExecutionSection
import com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode

@Composable
internal fun AutomationTaskForm(
    task: AutomationTask,
    name: String,
    triggers: TriggerFormState,
    models: List<ModelInfo>,
    presets: List<TavernPreset>,
    scope: AutomationScopeUiState,
    onName: (String) -> Unit,
    onTrigger: (TriggerFormState, TriggerKind) -> Unit,
    onChange: ((AutomationTask) -> AutomationTask) -> Unit,
    onModelChange: (String) -> Unit,
    onOpenTools: () -> Unit,
    onOpenBindings: () -> Unit,
    onSetGlobalScope: () -> Unit,
    onPickScope: (AutomationScopePickerMode) -> Unit,
    onPickTimerSession: () -> Unit = {},
    executionSelected: Boolean = true,
    onExecutionSelected: () -> Unit = {},
    feedback: @Composable () -> Unit = {},
) {
    val presetId = AgentConfigResolver.explicitAutomationValues(task.bindingOverrides).presetId
    val presetName = if (presetId.isEmpty()) automationInheritanceLabel(task.anchorType)
        else presets.firstOrNull { it.id == presetId }?.name ?: stringResource(R.string.automation_binding_unavailable)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL), modifier = Modifier.padding(bottom = Dimens.spacingL)) {
        EditorTextField(label = stringResource(R.string.automation_title_label), value = name, onValueChange = onName, maxLines = 1)
        TriggerSections(triggers, onTrigger, task.enabled)
        if (task.recipe != null) AutomationRecipeFields(task, executionSelected, onExecutionSelected, onChange, onPickTimerSession)
        else if (task.execution == com.mine.minechat.core.model.ExecutionKind.SESSION_WAKE) Text(executionLabel(task.execution))
        else ExecutionSection(
            task,
            executionSelected,
            { action -> onChange { it.copy(action = action) } },
            { execution ->
                onExecutionSelected()
                onChange { if (it.execution == execution) it else it.copy(execution = execution, returnResult = false) }
            },
            { position -> onChange { it.copy(position = position) } },
            { returnResult -> onChange { it.copy(returnResult = returnResult) } },
        )
        AutomationScopeSection(if (task.execution == com.mine.minechat.core.model.ExecutionKind.SESSION_WAKE) scope.copy(fixed = true) else scope, onSetGlobalScope, onPickScope)
        ConfigSection(
            task, models, models.firstOrNull { it.id == task.modelId }?.displayName, presetName,
            onModelChange, onOpenTools, onOpenBindings,
        )
        feedback()
        PlainToggleRow(
            label = stringResource(R.string.automation_enabled),
            checked = task.enabled,
            onCheckedChange = { enabled -> onChange { it.copy(enabled = enabled) } },
        )
    }
}

@Composable
internal fun AutomationTaskFormPreview() {
    AutomationTaskForm(
        task = AutomationTask("", "", anchorType = "", anchorId = ""),
        name = "", triggers = TriggerFormState(), models = emptyList(), presets = emptyList(),
        scope = AutomationScopeUiState(""), onName = {}, onTrigger = { _, _ -> },
        onChange = {}, onModelChange = {}, onOpenTools = {}, onOpenBindings = {},
        onSetGlobalScope = {}, onPickScope = {}, executionSelected = false,
    )
}
