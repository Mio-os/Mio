package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import org.koin.androidx.compose.koinViewModel

// 任务编辑器页（独立路由 AutomationTaskEditorRoute；taskId null = 新建）：四轴全量表单——
// 执行类型（主线程/子代理）× 范围（指定会话/指定助手/全部）× 触发器集合（六档多选）× 三件套。
// SYSTEM 任务 = 身份锁（标题/提示词/类型/范围不可改），触发器与三件套可改（触发条件用户自己选）。
@Composable
fun AutomationTaskEditorScreen(
    taskId: String?,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val s = state) {
        AutomationEditorState.Loading -> SettingsPage(title = "", onBack = onBack) {}
        is AutomationEditorState.Ready -> EditorForm(s.task, onBack, onSaved, viewModel)
    }
}

@Composable
private fun EditorForm(
    existing: AutomationTask?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AutomationEditorViewModel,
) {
    val locked = existing?.kind == AutomationKind.SYSTEM
    // 快照到达后按任务 id 重算初值（首帧 Loading 已挡掉空表单）
    val formKey = existing?.id ?: "new"
    var title by rememberSaveable(formKey) { mutableStateOf(existing?.title ?: "") }
    var prompt by rememberSaveable(formKey) { mutableStateOf(existing?.prompt ?: "") }
    var execution by remember(formKey) { mutableStateOf(existing?.execution ?: ExecutionKind.CHILD) }
    var anchorType by remember(formKey) { mutableStateOf(existing?.anchorType ?: "GLOBAL") }
    var anchorId by remember(formKey) { mutableStateOf(existing?.anchorId ?: "") }
    var triggerForm by remember(formKey) { mutableStateOf(formStateOf(existing?.triggers ?: emptyList())) }
    var modelId by remember(formKey) { mutableStateOf(existing?.modelId ?: "") }
    var presetId by remember(formKey) { mutableStateOf(existing?.presetId ?: "") }
    var toolGroups by remember(formKey) { mutableStateOf(existing?.toolGroups?.toSet() ?: emptySet()) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    SettingsPage(
        title = stringResource(if (existing == null) R.string.automation_create else R.string.automation_edit),
        onBack = onBack,
        topBarActions = {
            TextButton(
                onClick = {
                    val built = buildTriggers(triggerForm)
                    errorRes = when {
                        !locked && (title.isBlank() || prompt.isBlank()) -> R.string.automation_field_required
                        built.triggers.isEmpty() -> R.string.automation_error_no_trigger
                        built.invalid -> R.string.automation_field_invalid
                        !locked && anchorType != "GLOBAL" && anchorId.isBlank() -> R.string.automation_error_anchor
                        else -> null
                    }
                    if (errorRes == null) {
                        viewModel.save(
                            existingId = existing?.id,
                            title = title.trim(),
                            prompt = prompt.trim(),
                            execution = execution,
                            anchorType = anchorType,
                            anchorId = anchorId,
                            triggers = built.triggers,
                            modelId = modelId,
                            presetId = presetId,
                            toolGroups = toolGroups.toList(),
                            onSaved = onSaved,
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
            if (locked) {
                // SYSTEM 身份锁的知情行：可改面说清楚（触发方式与配置），不可改面不渲染输入
                Text(
                    text = stringResource(R.string.automation_system_locked_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            if (!locked) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.automation_title_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text(stringResource(R.string.automation_prompt_label)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                ExecutionScopeSection(
                    execution = execution,
                    onExecutionChange = { execution = it },
                    anchorType = anchorType,
                    onAnchorTypeChange = { anchorType = it; if (it == "GLOBAL") anchorId = "" },
                    anchorId = anchorId,
                    onAnchorIdChange = { anchorId = it },
                    viewModel = viewModel,
                )
            }
            TriggerSections(
                state = triggerForm,
                onChange = { triggerForm = it },
            )
            // 触发规则说明（贴近触发区，错误就地可见）
            Text(
                text = stringResource(R.string.automation_trigger_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
            ConfigSection(
                modelId = modelId,
                onModelChange = { modelId = it },
                presetId = presetId,
                onPresetChange = { presetId = it },
                toolGroups = viewModel.toolGroups,
                selectedGroups = toolGroups,
                onGroupToggle = { toolGroups = it },
                viewModel = viewModel,
            )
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

// 保存按钮的行内错误提示复用（详情页删除确认等场景不需要）
@Composable
internal fun ErrorHint(errorRes: Int?) {
    errorRes?.let {
        Text(
            text = stringResource(it),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
