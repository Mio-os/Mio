package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationAction

// 新建表单「配置」区：模型 / 预设两行（全局配置同款：主标题 + 副标题 + 胶囊，空 = 未选择）。
// 模型行行内锚定平铺菜单（长按当前项解绑写空串）；工具建完在详情页勾。纯 UI，状态由 EditorForm 持有。
@Composable
internal fun ConfigSection(
    action: AutomationAction,
    modelId: String,
    onModelChange: (String) -> Unit,
    presetId: String,
    onPresetChange: (String) -> Unit,
    viewModel: AutomationEditorViewModel,
) {
    val models by (if (action == AutomationAction.REPLY_IMAGE) viewModel.imageModels else viewModel.models)
        .collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    var showModelPicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }
    val none = stringResource(R.string.automation_none_selected)
    val untitled = stringResource(R.string.automation_anchor_untitled)

    CardGroup(title = { Text(stringResource(R.string.automation_config_section)) }) {
        item(
            onClick = { showModelPicker = !showModelPicker },
            headlineContent = {
                // 开合/拦截层/返回键归 AppPopover：开着时二次点本行 = 收（不穿透到行）
                AppPopover(expanded = showModelPicker, onDismiss = { showModelPicker = false }) {
                    Text(stringResource(when (action) {
                        AutomationAction.REPLY_IMAGE -> R.string.automation_image_model_label
                        AutomationAction.KNOWLEDGE_RETRIEVE -> R.string.automation_rewrite_model_label
                        else -> R.string.automation_model_label
                    }))
                    ModelSelectMenu(
                        models = models,
                        currentModelId = modelId,
                        onSelect = {
                            onModelChange(it)
                            showModelPicker = false
                        },
                        onDismissRequest = { showModelPicker = false },
                        expanded = showModelPicker,
                        onDeselect = {
                            onModelChange("")
                            showModelPicker = false
                        },
                    )
                }
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.automation_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(
                        modelName = models.firstOrNull { it.id == modelId }?.displayName,
                        noneText = none,
                    )
                }
            },
        )
        if (!action.usesSchedule) return@CardGroup
        item(
            onClick = { showPresetPicker = true },
            headlineContent = { Text(stringResource(R.string.automation_preset_label)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.automation_preset_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    WideCapsule(
                        text = presets.firstOrNull { it.id == presetId }?.name,
                        noneText = none,
                    )
                }
            },
        )
    }
    if (action == AutomationAction.STORY_SCENE) StoryPresetSection(presetId, onPresetChange, presets)
    if (showPresetPicker) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.automation_preset_label),
            options = listOf(OptionPickerItem("", none)) +
                presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            selectedId = presetId,
            onSelect = { onPresetChange(it); showPresetPicker = false },
            onDismiss = { showPresetPicker = false },
        )
    }
}
