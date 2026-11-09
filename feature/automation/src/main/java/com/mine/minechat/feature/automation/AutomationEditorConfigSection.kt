package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup

// 新建表单「配置」区：模型 / 预设两行（工具在详情页的偏好设置里选，此处不重复）。
// 空 = 跟随范围（进既有会话时用该会话自己的配置）。纯 UI，状态由 EditorForm 持有。
@Composable
internal fun ConfigSection(
    modelId: String,
    onModelChange: (String) -> Unit,
    presetId: String,
    onPresetChange: (String) -> Unit,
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
}
