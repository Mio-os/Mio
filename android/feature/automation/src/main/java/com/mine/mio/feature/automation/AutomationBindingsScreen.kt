package com.mine.mio.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.toggleGroupBinding
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.automation.component.BindingField
import com.mine.mio.feature.automation.component.BindingRows
import kotlin.reflect.KProperty1
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationBindingsScreen(taskId: String, onBack: () -> Unit, viewModel: AutomationBindingsViewModel = koinViewModel()) {
    val stateFlow = remember(taskId, viewModel) { viewModel.state(taskId) }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = AutomationBindingsUiState())
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(message) {
        message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }
    AutomationBindingsContent(
        state, onBack,
        onWrite = { field, transform -> viewModel.write(taskId, field, transform) },
    )
}

@Composable
fun AutomationDraftBindingsScreen(
    editor: AutomationEditorViewModel?,
    onBack: () -> Unit,
    viewModel: AutomationBindingsViewModel = koinViewModel(),
) {
    BackHandler(enabled = com.mine.mio.core.designsystem.component.LocalNavForeground.current, onBack = onBack)
    if (editor == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val stateFlow = remember(editor, viewModel) {
        viewModel.state(snapshotFlow { editor.draft })
    }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = AutomationBindingsUiState())
    AutomationBindingsContent(state, onBack, editor::writeBinding)
}

@Composable
private fun AutomationBindingsContent(
    state: AutomationBindingsUiState,
    onBack: () -> Unit,
    onWrite: (KProperty1<SessionConfig, *>, ((SessionConfig) -> SessionConfig)?) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.automation_bindings), onBack = onBack) {
        val task = state.task
        if (task != null) {
            val untitled = stringResource(R.string.automation_anchor_untitled)
            val values = AgentConfigResolver.explicitAutomationValues(task.bindingOverrides)
            BindingRows(taskBindingFields(state, values, untitled, onWrite),
                inherited = automationInheritanceLabel(task.anchorType), onReset = { onWrite(it, null) })
        }
    }
}

internal fun taskBindingFields(
    state: AutomationBindingsUiState,
    values: SessionConfig,
    untitled: String,
    onWrite: (KProperty1<SessionConfig, *>, ((SessionConfig) -> SessionConfig)?) -> Unit,
): List<BindingField> {
    fun single(
        binding: ConfigurationBinding,
        field: KProperty1<SessionConfig, String>,
        choices: List<OptionPickerItem>,
        select: (SessionConfig, String) -> SessionConfig,
    ) = BindingField(
        selected = setOf(field.get(values)).filterTo(mutableSetOf()) { it.isNotBlank() },
        options = choices,
        property = field,
        binding = binding,
    ) { id -> onWrite(field) { select(it, id) } }

    fun groups(
        binding: ConfigurationBinding,
        field: KProperty1<SessionConfig, List<String>>,
        choices: List<OptionPickerItem>,
        select: (SessionConfig, List<String>) -> SessionConfig,
    ) = BindingField(
        selected = field.get(values).toSet(),
        options = choices,
        multiple = true,
        property = field,
        binding = binding,
    ) { id -> onWrite(field) { current -> select(current, field.get(current).toggleGroupBinding(id, keepLast = true)) } }

    return buildList {
        add(single(ConfigurationBinding.Preset, SessionConfig::presetId, state.presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            { config, id -> config.copy(presetId = id) }))
        add(groups(ConfigurationBinding.Regex, SessionConfig::regexGroupIds, state.groups.regexes.map { OptionPickerItem(it.id, it.name) },
            { config, ids -> config.copy(regexGroupIds = ids) }))
        add(single(ConfigurationBinding.AdvancedImage, SessionConfig::advancedImageProfileId, state.resources.advancedProfiles.map { OptionPickerItem(it.id, it.name) },
            { config, id -> config.copy(advancedImageProfileId = id) }))
        add(single(ConfigurationBinding.Video, SessionConfig::videoProfileId, state.resources.videoProfiles.map { OptionPickerItem(it.id, it.name) },
            { config, id -> config.copy(videoProfileId = id) }))
        add(single(ConfigurationBinding.ImageModel, SessionConfig::imageModelId, state.resources.images.map { OptionPickerItem(it.id, it.displayName) },
            { config, id -> config.copy(imageModelId = id) }))
        add(single(ConfigurationBinding.CompressModel, SessionConfig::compressModelId, state.resources.compressModels.map { OptionPickerItem(it.id, it.displayName) },
            { config, id -> config.copy(compressModelId = id) }))
        add(single(ConfigurationBinding.Knowledge, SessionConfig::knowledgeBaseId, state.resources.knowledge.map { OptionPickerItem(it.id, it.name) },
            { config, id -> config.copy(knowledgeBaseId = id) }))
        if (state.showLinuxContainer) {
            add(single(ConfigurationBinding.Workspace, SessionConfig::containerId, state.resources.workspaces.map { OptionPickerItem(it.id, it.name) },
                { config, id -> config.copy(containerId = id) }))
        }
    }
}

@Composable
internal fun automationInheritanceLabel(anchorType: String): String = stringResource(when (anchorType) {
    "GLOBAL" -> R.string.automation_binding_follow_global
    "SESSION" -> R.string.automation_binding_follow_session
    else -> R.string.automation_binding_follow_scope
})

@Preview(showBackground = true)
@Composable
private fun AutomationBindingsPreview() {
    val task = AutomationTask(id = "preview", title = "每日整理", anchorType = "GLOBAL", anchorId = "")
    MioTheme {
        AutomationBindingsContent(AutomationBindingsUiState(task), {}, { _, _ -> })
    }
}
