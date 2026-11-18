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
import com.mine.minechat.core.model.SessionConfig
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationTaskEditorScreen(
    anchorSessionId: String? = null,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
    onOpenTools: (AutomationEditorViewModel) -> Unit = {},
    onOpenBindings: (AutomationEditorViewModel) -> Unit,
) {
    viewModel.initializeDraft(anchorSessionId)
    EditorForm(anchorSessionId, onBack, onSaved, viewModel, onOpenTools, onOpenBindings)
}

@Composable
private fun EditorForm(
    anchorSessionId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AutomationEditorViewModel,
    onOpenTools: (AutomationEditorViewModel) -> Unit,
    onOpenBindings: (AutomationEditorViewModel) -> Unit,
) {
    val sessionFlow = remember(viewModel, anchorSessionId) { anchorSessionId?.let(viewModel::observeSession) }
    val session = sessionFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    var name by viewModel::draftName
    var draft by viewModel::draft
    var triggers by viewModel::draftTriggers
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val sessions by viewModel.mainSessions.collectAsStateWithLifecycle()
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
        canSave = !viewModel.saving && (anchorSessionId == null || session != null),
        onSave = { viewModel.saveDraft({ error = it }, onSaved) },
    ) {
        AutomationTaskForm(
            task = plan,
            name = name,
            triggers = triggers,
            models = models,
            presets = presets,
            assistants = assistants,
            sessions = sessions,
            onName = { name = it },
            onTrigger = { next, _ -> triggers = next },
            onChange = { change -> draft = change(draft) },
            onModelChange = { id -> viewModel.writeBinding(SessionConfig::chatModelId) { it.copy(chatModelId = id) } },
            onOpenTools = { if (!viewModel.saving) onOpenTools(viewModel) },
            onOpenBindings = { if (!viewModel.saving) onOpenBindings(viewModel) },
            executionSelected = viewModel.draftExecutionSelected,
            onExecutionSelected = { viewModel.draftExecutionSelected = true },
            fixedSessionTitle = anchorSessionId?.let { session?.title ?: stringResource(R.string.automation_scope_session) },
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
