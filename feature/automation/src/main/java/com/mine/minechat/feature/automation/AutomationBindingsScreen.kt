package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    val task = state.task
    SettingsPage(title = stringResource(R.string.automation_bindings), onBack = onBack) {
        val config = task?.resolvedConfig
        if (task != null && config != null) TaskBindingRows(state, task, config,
            onSource = { viewModel.setSource(taskId, it) },
            onWrite = { field, transform -> viewModel.write(taskId, field, transform) },
        )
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
    val values = config.values
    val global = stringResource(R.string.automation_scope_global)
    val none = stringResource(R.string.automation_none_selected)
    val taskLabel = stringResource(R.string.automation_binding_task_source)
    val defaultLabel = stringResource(R.string.automation_binding_builtin_source)
    fun label(source: AgentConfigSource?) = when (source?.scope) {
        AgentConfigScope.AUTOMATION -> taskLabel
        AgentConfigScope.ASSISTANT -> state.assistants.firstOrNull { it.id == source.ownerId }?.name ?: source.ownerId
        AgentConfigScope.GLOBAL -> global
        else -> defaultLabel
    }
    BindingRows(listOf(
        BindingField(stringResource(R.string.automation_binding_base), null, setOf(task.configBase.ownerId),
            listOf(OptionPickerItem("", global)) + state.assistants.map { OptionPickerItem(it.id, it.name) }) {
            onSource(it)
        },
        BindingField(stringResource(R.string.automation_preset_label), label(config.sources[SessionConfig::presetId.name]), setOf(values.presetId),
            listOf(OptionPickerItem("", none)) + state.presets.map { OptionPickerItem(it.id, it.name) }, property = SessionConfig::presetId) { id ->
            onWrite(SessionConfig::presetId) { it.copy(presetId = id) }
        },
        BindingField(stringResource(R.string.automation_binding_workspace), label(config.sources[SessionConfig::workenvId.name]), setOf(values.workenvId),
            listOf(OptionPickerItem("", none)) + state.resources.workspaces.map { OptionPickerItem(it.id, it.name) }, property = SessionConfig::workenvId) { id ->
            onWrite(SessionConfig::workenvId) { it.copy(workenvId = id) }
        },
        BindingField(stringResource(R.string.automation_binding_knowledge), label(config.sources[SessionConfig::knowledgeBaseId.name]), setOf(values.knowledgeBaseId),
            listOf(OptionPickerItem("", none)) + state.resources.knowledge.map { OptionPickerItem(it.id, it.name) }, property = SessionConfig::knowledgeBaseId) { id ->
            onWrite(SessionConfig::knowledgeBaseId) { it.copy(knowledgeBaseId = id) }
        },
        BindingField(stringResource(R.string.automation_binding_image), label(config.sources[SessionConfig::imageModelId.name]), setOf(values.imageModelId),
            listOf(OptionPickerItem("", none)) + state.resources.images.map { OptionPickerItem(it.id, it.displayName) }, property = SessionConfig::imageModelId) { id ->
            onWrite(SessionConfig::imageModelId) { it.copy(imageModelId = id) }
        },
        BindingField(stringResource(R.string.automation_binding_world_books), label(config.sources[SessionConfig::worldBookGroupIds.name]),
            values.worldBookGroupIds.toSet(), state.groups.books.map { OptionPickerItem(it.id, it.name) },
            property = SessionConfig::worldBookGroupIds, onClear = {
                onWrite(SessionConfig::worldBookGroupIds) { it.copy(worldBookGroupIds = emptyList()) }
            }) { id ->
            onWrite(SessionConfig::worldBookGroupIds) { it.copy(worldBookGroupIds = it.worldBookGroupIds.toggleGroupBinding(id)) }
        },
        BindingField(stringResource(R.string.automation_binding_regex), label(config.sources[SessionConfig::regexGroupIds.name]),
            values.regexGroupIds.toSet(), state.groups.regexes.map { OptionPickerItem(it.id, it.name) },
            property = SessionConfig::regexGroupIds, onClear = {
                onWrite(SessionConfig::regexGroupIds) { it.copy(regexGroupIds = emptyList()) }
            }) { id ->
            onWrite(SessionConfig::regexGroupIds) { it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id)) }
        },
    ), onInherit = { onWrite(it, null) })
}

@Preview(showBackground = true)
@Composable
private fun AutomationBindingsPreview() {
    val config = AgentConfigBaseline(SessionConfig(), emptyMap())
    val task = AutomationTask(id = "preview", title = "每日整理", anchorType = "GLOBAL", anchorId = "")
    MineChatTheme {
        SettingsPage(title = stringResource(R.string.automation_bindings), onBack = {}) {
            TaskBindingRows(AutomationBindingsUiState(), task, config, onSource = {}, onWrite = { _, _ -> })
        }
    }
}
