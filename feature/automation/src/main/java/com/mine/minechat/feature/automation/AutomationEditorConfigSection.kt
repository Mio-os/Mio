package com.mine.minechat.feature.automation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import com.mine.minechat.core.designsystem.component.CardGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID

// 编辑器「配置」区：三件套（模型/预设/工具组）；每项「跟随范围」缺省 = 继承锚解析。
// 纯 UI，状态由 EditorForm 持有。

@Composable
internal fun ConfigSection(
    modelId: String,
    onModelChange: (String) -> Unit,
    presetId: String,
    onPresetChange: (String) -> Unit,
    toolGroups: List<String>,
    selectedGroups: Set<String>,
    onGroupToggle: (Set<String>) -> Unit,
    viewModel: AutomationEditorViewModel,
) {
    val models by viewModel.models.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    var showModelPicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }
    val modelName = models.firstOrNull { it.id == modelId }?.displayName
    val presetName = presets.firstOrNull { it.id == presetId }?.name

    CardGroup(title = { Text(stringResource(R.string.automation_config_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.automation_config_desc)) },
        )
        item(
            onClick = { showModelPicker = true },
            headlineContent = { Text(stringResource(R.string.automation_model_label)) },
            supportingContent = {
                Text(
                    modelId.takeIf { it.isNotBlank() }?.let { modelName ?: it }
                        ?: stringResource(R.string.automation_config_follow),
                )
            },
        )
        item(
            onClick = { showPresetPicker = true },
            headlineContent = { Text(stringResource(R.string.automation_preset_label)) },
            supportingContent = {
                Text(
                    presetId.takeIf { it.isNotBlank() }?.let { presetName ?: it }
                        ?: stringResource(R.string.automation_config_follow),
                )
            },
        )
    }
    if (showModelPicker) {
        OptionPicker(
            titleRes = R.string.automation_model_label,
            options = models.map { it.id to it.displayName },
            selectedId = modelId,
            onSelect = { onModelChange(it); showModelPicker = false },
            onDismiss = { showModelPicker = false },
        )
    }
    if (showPresetPicker) {
        OptionPicker(
            titleRes = R.string.automation_preset_label,
            options = presets.map { it.id to it.name },
            selectedId = presetId,
            onSelect = { onPresetChange(it); showPresetPicker = false },
            onDismiss = { showPresetPicker = false },
        )
    }
    // 工具组勾选（chips；不勾 = 跟随范围）
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(R.string.automation_tools_label),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            toolGroups.forEach { group ->
                FilterChip(
                    selected = group in selectedGroups,
                    onClick = {
                        onGroupToggle(if (group in selectedGroups) selectedGroups - group else selectedGroups + group)
                    },
                    label = { Text(groupLabel(group)) },
                )
            }
        }
    }
}

// 工具组人读标签（组 id → 中文名；未知组兜底回 id；纯函数——常量表无资源依赖）
internal fun groupLabel(groupId: String): String = when (groupId) {
    MEMORY_TOOL_ID -> "记忆"
    AGENT_TOOL_ID -> "子代理"
    SCHEDULE_TOOL_ID -> "定时唤醒"
    KNOWLEDGE_TOOL_ID -> "知识检索"
    WORKENV_TOOL_ID -> "工作环境"
    WEBGRAB_TOOL_ID -> "网页抓取"
    MOEGIRL_TOOL_ID -> "萌娘百科"
    HANIME_TOOL_ID -> "Hanime"
    IMAGE_TOOL_ID -> "生图"
    TODO_TOOL_ID -> "任务清单"
    GOAL_TOOL_ID -> "目标"
    SESSION_TOOL_ID -> "会话工具"
    INTERACTION_TOOL_ID -> "交互"
    JOB_TOOL_ID -> "后台作业"
    SEARCH_TOOL_ID -> "工具发现"
    else -> groupId
}
