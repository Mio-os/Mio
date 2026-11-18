package com.mine.minechat.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.toggleGroupBinding
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.automation.component.BindingField
import com.mine.minechat.feature.automation.component.BindingRows
import kotlin.reflect.KProperty1
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationBindingsScreen(taskId: String, onBack: () -> Unit, viewModel: AutomationBindingsViewModel = koinViewModel()) {
    val stateFlow = remember(taskId, viewModel) { viewModel.state(taskId) }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = AutomationBindingsUiState())
    AutomationBindingsContent(
        state, onBack, onSource = { viewModel.setSource(taskId, it) },
        onWrite = { field, transform -> viewModel.write(taskId, field, transform) },
    )
}

@Composable
fun AutomationDraftBindingsScreen(
    editor: AutomationEditorViewModel?,
    onBack: () -> Unit,
    viewModel: AutomationBindingsViewModel = koinViewModel(),
) {
    BackHandler(onBack = onBack)
    if (editor == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val stateFlow = remember(editor, viewModel) {
        viewModel.state(snapshotFlow { editor.draft.copy(resolvedConfig = editor.bindingConfig) })
    }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = AutomationBindingsUiState())
    AutomationBindingsContent(state, onBack, editor::setConfigBase, editor::writeBinding)
}

@Composable
private fun AutomationBindingsContent(
    state: AutomationBindingsUiState,
    onBack: () -> Unit,
    onSource: (String) -> Unit,
    onWrite: (KProperty1<SessionConfig, *>, ((SessionConfig) -> SessionConfig)?) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.automation_bindings), onBack = onBack) {
        val task = state.task
        val config = task?.resolvedConfig
        if (config != null) TaskBindingRows(state, task, config, onSource, onWrite)
    }
}

@Composable
private fun TaskBindingRows(
    state: AutomationBindingsUiState,
    task: AutomationTask,
    config: AgentConfigBaseline,
    onSource: (String) -> Unit,
    onWrite: (KProperty1<SessionConfig, *>, ((SessionConfig) -> SessionConfig)?) -> Unit,
) {
    val global = stringResource(R.string.automation_binding_global_source)
    val none = stringResource(R.string.automation_none_selected)
    val untitled = stringResource(R.string.automation_anchor_untitled)
    val taskLabel = stringResource(R.string.automation_binding_task_source)
    val defaultLabel = stringResource(R.string.automation_binding_builtin_source)
    fun label(source: AgentConfigSource?) = when (source?.scope) {
        AgentConfigScope.AUTOMATION -> taskLabel
        AgentConfigScope.ASSISTANT -> state.assistants.firstOrNull { it.id == source.ownerId }?.name ?: source.ownerId
        AgentConfigScope.GLOBAL -> global
        else -> defaultLabel
    }
    val source = BindingField(
        title = stringResource(R.string.automation_binding_base),
        source = null,
        selected = setOf(task.configBase.ownerId),
        options = listOf(OptionPickerItem("", global)) + state.assistants.map { OptionPickerItem(it.id, it.name) },
        onSelect = onSource,
    )
    BindingRows(listOf(source) + taskBindingFields(state, config, none, untitled, ::label, onWrite),
        onInherit = { onWrite(it, null) })
}

private fun taskBindingFields(
    state: AutomationBindingsUiState,
    config: AgentConfigBaseline,
    none: String,
    untitled: String,
    label: (AgentConfigSource?) -> String,
    onWrite: (KProperty1<SessionConfig, *>, ((SessionConfig) -> SessionConfig)?) -> Unit,
): List<BindingField> {
    val values = config.values
    fun single(
        binding: ConfigurationBinding,
        field: KProperty1<SessionConfig, String>,
        choices: List<OptionPickerItem>,
        select: (SessionConfig, String) -> SessionConfig,
    ) = BindingField(
        title = null,
        source = label(config.sources[field.name]),
        selected = setOf(field.get(values)),
        options = listOf(OptionPickerItem("", none)) + choices,
        property = field,
        binding = binding,
    ) { id -> onWrite(field) { select(it, id) } }

    fun groups(
        binding: ConfigurationBinding,
        field: KProperty1<SessionConfig, List<String>>,
        choices: List<OptionPickerItem>,
        select: (SessionConfig, List<String>) -> SessionConfig,
    ) = BindingField(
        title = null,
        source = label(config.sources[field.name]),
        selected = field.get(values).toSet(),
        options = choices,
        onClear = { onWrite(field) { select(it, emptyList()) } },
        property = field,
        binding = binding,
    ) { id -> onWrite(field) { select(it, field.get(it).toggleGroupBinding(id)) } }

    return listOf(
        single(ConfigurationBinding.Preset, SessionConfig::presetId, state.presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            { config, id -> config.copy(presetId = id) }),
        groups(ConfigurationBinding.WorldBook, SessionConfig::worldBookGroupIds, state.groups.books.map { OptionPickerItem(it.id, it.name) },
            { config, ids -> config.copy(worldBookGroupIds = ids) }),
        groups(ConfigurationBinding.Regex, SessionConfig::regexGroupIds, state.groups.regexes.map { OptionPickerItem(it.id, it.name) },
            { config, ids -> config.copy(regexGroupIds = ids) }),
        single(ConfigurationBinding.ImageModel, SessionConfig::imageModelId, state.resources.images.map { OptionPickerItem(it.id, it.displayName) },
            { config, id -> config.copy(imageModelId = id) }),
        single(ConfigurationBinding.CompressModel, SessionConfig::compressModelId, state.resources.compressModels.map { OptionPickerItem(it.id, it.displayName) },
            { config, id -> config.copy(compressModelId = id) }),
        single(ConfigurationBinding.Flow, SessionConfig::flowId, state.resources.flows.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) },
            { config, id -> config.copy(flowId = id) }),
        single(ConfigurationBinding.Knowledge, SessionConfig::knowledgeBaseId, state.resources.knowledge.map { OptionPickerItem(it.id, it.name) },
            { config, id -> config.copy(knowledgeBaseId = id) }),
        single(ConfigurationBinding.Workspace, SessionConfig::workenvId, state.resources.workspaces.map { OptionPickerItem(it.id, it.name) },
            { config, id -> config.copy(workenvId = id) }),
    )
}

@Preview(showBackground = true)
@Composable
private fun AutomationBindingsPreview() {
    val config = AgentConfigBaseline(SessionConfig(), emptyMap())
    val task = AutomationTask(id = "preview", title = "每日整理", anchorType = "GLOBAL", anchorId = "")
    MineChatTheme {
        AutomationBindingsContent(AutomationBindingsUiState(task.copy(resolvedConfig = config)), {}, {}, { _, _ -> })
    }
}
