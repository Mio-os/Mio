package com.mine.minechat.feature.automation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.automation.navigation.OpenAutomationScopePicker
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationTaskEditorScreen(
    anchorSessionId: String? = null,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
    onOpenTools: (AutomationEditorViewModel) -> Unit = {},
    onOpenBindings: (AutomationEditorViewModel) -> Unit,
    onOpenScope: OpenAutomationScopePicker,
) {
    viewModel.initializeDraft(anchorSessionId)
    EditorForm(anchorSessionId, onBack, onSaved, viewModel, onOpenTools, onOpenBindings, onOpenScope)
}

@Composable
private fun EditorForm(
    anchorSessionId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AutomationEditorViewModel,
    onOpenTools: (AutomationEditorViewModel) -> Unit,
    onOpenBindings: (AutomationEditorViewModel) -> Unit,
    onOpenScope: OpenAutomationScopePicker,
) {
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    var name by viewModel::draftName
    var draft by viewModel::draft
    var triggers by viewModel::draftTriggers
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val scope = automationScopeState(draft, assistants, anchorSessionId != null, viewModel::observeSession)
    var error by remember { mutableStateOf<Int?>(null) }
    val config = viewModel.bindingConfig?.values
    val plan = draft.copy(
        triggers = buildTriggers(triggers).triggers,
        modelId = config?.chatModelId.orEmpty(),
        presetId = config?.presetId.orEmpty(),
        toolGroups = config?.localTools.orEmpty(),
    )

    AutomationCreatePage(
        onBack,
        canSave = !viewModel.saving && (anchorSessionId == null || scope.session != null),
        onSave = { viewModel.saveDraft({ error = it }, onSaved) },
    ) {
        AutomationTaskForm(
            task = plan,
            name = name,
            triggers = triggers,
            models = models,
            presets = presets,
            scope = scope,
            onName = { name = it },
            onTrigger = { next, _ -> triggers = next },
            onChange = { change -> draft = change(draft) },
            onModelChange = { id -> viewModel.writeBinding(SessionConfig::chatModelId) { it.copy(chatModelId = id) } },
            onOpenTools = { if (!viewModel.saving) onOpenTools(viewModel) },
            onOpenBindings = { if (!viewModel.saving) onOpenBindings(viewModel) },
            onSetGlobalScope = { viewModel.setScope(AutomationTarget.All) },
            onPickScope = { mode ->
                if (!viewModel.saving) onOpenScope(scope.picker(mode)) { target -> viewModel.setScope(target) }
            },
            onPickDispatchTarget = { assistant ->
                onOpenScope(scope.picker(if (assistant) com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode.ASSISTANT else com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode.SESSION)) { target ->
                    val recipe = requireNotNull(draft.recipe)
                    draft = draft.copy(recipe = if (assistant) recipe.copy(targetAssistantId = target.anchorId)
                        else recipe.copy(timerSessionId = target.anchorId))
                    com.mine.minechat.core.domain.repository.AutomationScopeResult.APPLIED
                }
            },
            executionSelected = viewModel.draftExecutionSelected,
            onExecutionSelected = { viewModel.draftExecutionSelected = true },
        ) {
            error?.let { Text(stringResource(it), color = MaterialTheme.textColors.danger) }
        }
    }
}

@Composable
private fun AutomationCreatePage(
    onBack: () -> Unit,
    canSave: Boolean,
    onSave: () -> Unit,
    content: @Composable () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.automation_create),
        onBack = onBack,
        topBarActions = {
            TextButton(enabled = canSave, onClick = onSave) { Text(stringResource(R.string.automation_save)) }
        },
    ) { content() }
}

@Preview
@Composable
private fun AutomationCreatePagePreview() {
    MineChatTheme { AutomationCreatePage({}, true, {}, content = { AutomationTaskFormPreview() }) }
}
