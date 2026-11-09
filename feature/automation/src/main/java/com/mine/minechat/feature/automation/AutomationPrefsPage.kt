package com.mine.minechat.feature.automation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationTask
import org.koin.androidx.compose.koinViewModel

// 偏好设置页（详情页「执行类型」→ 本页）：谷歌设置列表样式，一行一项——
// 模型 / 预设 / 工具 三项分开，各进各的页。
@Composable
fun AutomationPrefsScreen(
    taskId: String,
    onBack: () -> Unit = {},
    onOpenModel: (String) -> Unit = {},
    onOpenPreset: (String) -> Unit = {},
    onOpenTool: (String) -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val follow = stringResource(R.string.automation_config_follow)

    TaskPage(taskId, stringResource(R.string.automation_prefs_title), viewModel, onBack) { task ->
        val modelName = models.firstOrNull { it.id == task.modelId }?.displayName
        val presetName = presets.firstOrNull { it.id == task.presetId }?.name
        CardGroup {
            item(
                onClick = { onOpenModel(task.id) },
                headlineContent = { Text(stringResource(R.string.automation_model_label)) },
                supportingContent = { PrefsValue(modelName ?: follow, modelName == null) },
            )
            item(
                onClick = { onOpenPreset(task.id) },
                headlineContent = { Text(stringResource(R.string.automation_preset_label)) },
                supportingContent = { PrefsValue(presetName ?: follow, presetName == null) },
            )
            item(
                onClick = { onOpenTool(task.id) },
                headlineContent = { Text(stringResource(R.string.automation_tools_label)) },
                supportingContent = {
                    val summary = toolsSummary(task)
                    PrefsValue(summary.ifBlank { follow }, summary.isBlank())
                },
            )
        }
    }
}

// 行副内容：当前值（未设 = 次色「跟随范围」）
@Composable
private fun PrefsValue(text: String, isFollow: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = if (isFollow) MaterialTheme.textColors.secondary else MaterialTheme.textColors.primary,
    )
}

// 工具行摘要：已勾的工具集人读名（空 = 跟随范围）
private fun toolsSummary(task: AutomationTask): String =
    task.toolGroups.joinToString("、") { groupLabel(it) }
