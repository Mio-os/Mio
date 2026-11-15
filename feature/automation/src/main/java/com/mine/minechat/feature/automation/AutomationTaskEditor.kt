package com.mine.minechat.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.isSupportedSetup
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationTaskEditorScreen(
    taskId: String?,
    fallback: AutomationTask? = null,
    anchorSessionId: String? = null,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
    tools: @Composable (List<String>, (String, Boolean) -> Unit) -> Unit = { _, _ -> },
) {
    remember(viewModel, taskId, fallback) { fallback?.takeIf { it.id == taskId }?.let(viewModel::seed); true }
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val s = state) {
        AutomationEditorState.Loading -> SettingsPage(title = "", onBack = onBack) {}
        is AutomationEditorState.Ready -> EditorForm(s.task, anchorSessionId, onBack, onSaved, viewModel, tools)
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
    tools: @Composable (List<String>, (String, Boolean) -> Unit) -> Unit,
) {
    val session by remember(viewModel, anchorSessionId) { viewModel.observeSession(anchorSessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val formKey = existing?.id ?: "new"
    var name by rememberSaveable(formKey) { mutableStateOf(existing?.title.orEmpty()) }
    var draft by remember(formKey, anchorSessionId) {
        mutableStateOf(existing?.let { if (it.presetBindingRequired) it.copy(presetId = "") else it } ?: AutomationTask(
            id = "", title = "", prompt = "",
            anchorType = if (anchorSessionId == null) "GLOBAL" else "SESSION",
            anchorId = anchorSessionId.orEmpty(),
            execution = if (anchorSessionId == null) ExecutionKind.CHILD else ExecutionKind.DELIVER,
        ))
    }
    var triggers by remember(formKey) { mutableStateOf(formStateOf(draft.triggers)) }
    var choosingPreset by remember { mutableStateOf(false) }
    var choosingTools by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val validPreset = presets.any { it.id == draft.presetId }
    val plan = draft.copy(triggers = buildTriggers(triggers).triggers)
    if (choosingTools) {
        BackHandler { choosingTools = false }
        SettingsPage(title = stringResource(R.string.automation_tools_label), onBack = { choosingTools = false }) {
            tools(draft.toolGroups) { group, enabled ->
                draft = draft.copy(toolGroups = if (enabled) (draft.toolGroups + group).distinct() else draft.toolGroups - group)
            }
        }
        return
    }

    SettingsPage(
        title = stringResource(if (existing == null) R.string.automation_create else R.string.automation_edit),
        onBack = onBack,
        topBarActions = {
            TextButton(
                enabled = (anchorSessionId == null || session != null),
                onClick = {
                    val built = buildTriggers(triggers)
                    error = when {
                        name.isBlank() -> R.string.automation_field_required
                        !validPreset -> R.string.automation_preset_required
                        built.invalid -> R.string.automation_field_invalid
                        built.triggers.isEmpty() -> R.string.automation_error_no_trigger
                        !plan.isSupportedSetup() -> R.string.automation_execution_incompatible
                        draft.anchorType != "GLOBAL" && draft.anchorId.isBlank() -> R.string.automation_error_anchor
                        else -> null
                    }
                    if (error == null) viewModel.save(
                        existingId = existing?.id,
                        title = name.trim(),
                        execution = draft.execution,
                        anchorType = draft.anchorType,
                        anchorId = draft.anchorId,
                        triggers = built.triggers,
                        modelId = draft.modelId,
                        presetId = draft.presetId,
                        toolGroups = draft.toolGroups,
                        position = draft.position,
                        returnResult = draft.returnResult,
                        enabled = draft.enabled,
                        anchorSessionId = anchorSessionId,
                        onInvalid = { error = R.string.automation_preset_required },
                        onMissingTarget = { error = R.string.automation_task_missing },
                        onSaved = onSaved,
                    )
                },
            ) { Text(stringResource(R.string.automation_save)) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL), modifier = Modifier.padding(bottom = Dimens.spacingL)) {
            EditorTextField(value = name, onValueChange = { name = it },
                label = stringResource(R.string.automation_title_label), maxLines = 1)
            TriggerSections(triggers, { next, _ -> triggers = next }, draft.enabled)
            if (draft.kind != AutomationKind.SYSTEM) ExecutionSection(
                plan,
                { draft = draft.copy(execution = it, returnResult = it == ExecutionKind.INJECT) },
                { draft = draft.copy(position = it) },
                { draft = draft.copy(returnResult = it) },
            )
            EditorScopeSection(
                anchorType = draft.anchorType,
                onAnchorTypeChange = { draft = draft.copy(anchorType = it, anchorId = "") },
                anchorId = draft.anchorId,
                onAnchorIdChange = { draft = draft.copy(anchorId = it) },
                viewModel = viewModel,
                fixedSession = anchorSessionId != null || existing?.anchorType == "SESSION",
                sessionTitle = session?.title,
            )
            ConfigSection(
                draft, models, models.firstOrNull { it.id == draft.modelId }?.displayName,
                presets.firstOrNull { it.id == draft.presetId }?.name,
                { draft = draft.copy(modelId = it) }, { choosingPreset = true }, { choosingTools = true },
            )
            PlainToggleRow(stringResource(R.string.automation_enabled), draft.enabled, { draft = draft.copy(enabled = it) })
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (choosingPreset) AutomationPresetPicker(
        presets, draft.presetId, { draft = draft.copy(presetId = it) }, { choosingPreset = false },
    )
}
