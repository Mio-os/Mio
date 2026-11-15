package com.mine.minechat.feature.automation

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
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import org.koin.androidx.compose.koinViewModel

// 任务编辑器页（独立路由 AutomationTaskEditorRoute）：
// 新建 = 全量四轴表单（执行类型 × 范围 × 触发器 × 模型/预设）；
// 既有任务 = 只改标题与提示词（执行类型/范围/触发/三件套全归详情页就地改）。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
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
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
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
    val isCreate = existing == null
    val session by remember(viewModel, anchorSessionId) { viewModel.observeSession(anchorSessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    // 快照到达后按任务 id 重算初值（首帧 Loading 已挡掉空表单）
    val formKey = existing?.id ?: "new"
    var action by remember(formKey) { mutableStateOf(existing?.action ?: AutomationAction.PROMPT) }
    var title by rememberSaveable(formKey) { mutableStateOf(existing?.title ?: "") }
    var prompt by rememberSaveable(formKey) { mutableStateOf(existing?.prompt ?: "") }
    var execution by remember(formKey) { mutableStateOf(existing?.execution ?: if (anchorSessionId == null) ExecutionKind.CHILD else ExecutionKind.DELIVER) }
    var anchorType by remember(formKey) { mutableStateOf(existing?.anchorType ?: "GLOBAL") }
    var anchorId by remember(formKey) { mutableStateOf(existing?.anchorId ?: "") }
    var triggerForm by remember(formKey) { mutableStateOf(formStateOf(existing?.triggers ?: emptyList())) }
    var modelId by remember(formKey) { mutableStateOf(existing?.modelId ?: "") }
    var presetId by remember(formKey) { mutableStateOf(existing?.presetId ?: "") }
    var toolGroups by remember(formKey) { mutableStateOf(existing?.toolGroups.orEmpty()) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    SettingsPage(
        title = stringResource(if (isCreate) R.string.automation_create else R.string.automation_edit),
        onBack = onBack,
        topBarActions = {
            TextButton(
                enabled = anchorSessionId == null || session != null,
                onClick = {
                    val built = buildTriggers(triggerForm)
                    errorRes = when {
                        title.isBlank() || action == AutomationAction.PROMPT && prompt.isBlank() -> R.string.automation_field_required
                        isCreate && action.usesSchedule && built.invalid -> R.string.automation_field_invalid
                        isCreate && action.usesSchedule && built.triggers.isEmpty() -> R.string.automation_error_no_trigger
                        isCreate && anchorType == "ASSISTANT" && anchorId.isBlank() -> R.string.automation_error_anchor
                        else -> null
                    }
                    if (errorRes == null) {
                        viewModel.save(
                            existingId = existing?.id,
                            title = title.trim(),
                            prompt = prompt.trim(),
                            // 既有任务：执行类型/范围/触发/三件套全归详情页，此处原样带回
                            execution = if (isCreate) execution else existing.execution,
                            anchorType = if (isCreate) anchorType else existing.anchorType,
                            anchorId = if (isCreate) anchorId else existing.anchorId,
                            triggers = if (isCreate) built.triggers else existing.triggers,
                            modelId = if (isCreate) modelId else existing.modelId,
                            presetId = if (isCreate) presetId else existing.presetId,
                            toolGroups = toolGroups,
                            action = action,
                            onSaved = onSaved,
                            anchorSessionId = anchorSessionId,
                            onMissingTarget = { errorRes = if (isCreate) R.string.automation_session_missing else R.string.automation_task_missing },
                        )
                    }
                },
            ) { Text(stringResource(R.string.automation_save)) }
        },
    ) {
        // SettingsPage 内容槽自带整页滚动——此处不得再套 verticalScroll（嵌套 = 无穷高度崩溃）
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            if (isCreate) ActionSection(action) { next ->
                action = next
                modelId = ""
                presetId = if (next == AutomationAction.STORY_SCENE) com.mine.minechat.core.model.STORY_PRESET_ID else ""
                if (next == AutomationAction.MEMORY_CONSOLIDATE && triggerForm == formStateOf(emptyList())) {
                    triggerForm = formStateOf(listOf(com.mine.minechat.core.model.AutomationTrigger.Rounds(6)))
                }
            }
            EditorTextField(
                label = stringResource(R.string.automation_title_label),
                value = title,
                onValueChange = { title = it },
            )
            EditorTextField(
                label = stringResource(R.string.automation_prompt_label),
                value = prompt,
                onValueChange = { prompt = it },
                minLines = 3,
                // 任务提示词本就可能很长：不设上限，随内容长高（原为无上限手写框）
                maxLines = Int.MAX_VALUE,
            )
            if (isCreate) {
                ExecutionScopeSection(
                    showExecution = action == AutomationAction.PROMPT,
                    execution = execution,
                    onExecutionChange = { execution = it },
                    anchorType = anchorType,
                    onAnchorTypeChange = { anchorType = it; if (it == "GLOBAL") anchorId = "" },
                    anchorId = anchorId,
                    onAnchorIdChange = { anchorId = it },
                    viewModel = viewModel,
                    fixedSession = anchorSessionId != null,
                    sessionTitle = session?.title?.takeIf { it.isNotBlank() },
                )
                if (action.usesSchedule) TriggerSections(
                    state = triggerForm,
                    onChange = { next, _ -> triggerForm = next },
                )
                if (action.usesSchedule) Text(
                    text = stringResource(R.string.automation_trigger_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
                ConfigSection(
                    action = action,
                    modelId = modelId,
                    onModelChange = { modelId = it },
                    presetId = presetId,
                    onPresetChange = { presetId = it },
                    viewModel = viewModel,
                )
                if (action.usesSchedule) tools(toolGroups) { group, enabled ->
                    toolGroups = if (enabled) (toolGroups + group).distinct() else toolGroups - group
                }
            }
            errorRes?.let {
                Text(
                    text = stringResource(it),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
