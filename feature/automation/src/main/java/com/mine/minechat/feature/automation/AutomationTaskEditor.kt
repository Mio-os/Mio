package com.mine.minechat.feature.automation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.model.AutomationTask
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationTaskEditorScreen(
    taskId: String?,
    fallback: AutomationTask? = null,
    anchorSessionId: String? = null,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
    onOpenTools: (AutomationEditorViewModel) -> Unit = {},
) {
    remember(viewModel, taskId, fallback) { fallback?.takeIf { it.id == taskId }?.let(viewModel::seed); true }
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val s = state) {
        AutomationEditorState.Loading -> SettingsPage(title = "", onBack = onBack) {}
        is AutomationEditorState.Ready -> EditorForm(s.task, anchorSessionId, onBack, onSaved, viewModel, onOpenTools)
        AutomationEditorState.Missing -> SettingsPage(title = stringResource(R.string.automation_edit), onBack = onBack) {
            Text(stringResource(R.string.automation_task_missing))
        }
    }
}

@Composable
private fun EditorForm(
    existing: AutomationTask?,
    anchorSessionId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AutomationEditorViewModel,
    onOpenTools: (AutomationEditorViewModel) -> Unit,
) {
    val session by remember(viewModel, anchorSessionId) { viewModel.observeSession(anchorSessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    viewModel.initializeDraft(existing, anchorSessionId)
    var name by viewModel::draftName
    var draft by viewModel::draft
    var triggers by viewModel::draftTriggers
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val sessions by viewModel.mainSessions.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<Int?>(null) }
    val plan = draft.copy(triggers = buildTriggers(triggers).triggers)

    SettingsPage(
        title = stringResource(if (existing == null) R.string.automation_create else R.string.automation_edit),
        onBack = onBack,
        topBarActions = {
            TextButton(
                enabled = (anchorSessionId == null || session != null),
                onClick = { viewModel.saveDraft(existing?.id, anchorSessionId, { error = it }, onSaved) },
            ) { Text(stringResource(R.string.automation_save)) }
        },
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
            onOpenTools = { onOpenTools(viewModel) },
            executionSelected = viewModel.draftExecutionSelected,
            onExecutionSelected = { viewModel.draftExecutionSelected = true },
            fixedSessionTitle = anchorSessionId?.let { session?.title ?: stringResource(R.string.automation_scope_session) },
        ) {
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        }
    }
}
