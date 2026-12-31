package com.mine.mio.feature.automation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ConfigurationValue
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.component.rememberModelBinding
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ModelInfo

// 模型、资源绑定与工具组共用一个配置分区。
// 模型行复用公共 rememberModelBinding：点击选择/更换，长按整行或菜单内当前项直接清除。
@Composable
internal fun ConfigSection(
    task: AutomationTask,
    models: List<ModelInfo>,
    presetName: String?,
    onModelChange: (String) -> Unit,
    onOpenTools: () -> Unit,
    onOpenBindings: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    val none = stringResource(R.string.automation_none_selected)
    val modelRow = rememberModelBinding(
        title = stringResource(R.string.automation_model_label),
        selectedId = task.modelId,
        models = models,
        onSelect = onModelChange,
        description = stringResource(R.string.automation_model_desc),
        noneText = none,
    )
    val toolsValue = if (task.toolGroups.isEmpty()) {
        stringResource(R.string.automation_tools_none)
    } else {
        stringResource(R.string.automation_tool_count, task.toolGroups.size)
    }
    CardGroup(title = { Text(stringResource(R.string.automation_config_section)) }) {
        modelRow()
        item(
            onClick = onOpenBindings,
            headlineContent = { Text(stringResource(R.string.automation_bindings)) },
            supportingContent = {
                ConfigurationValue(stringResource(R.string.automation_preset_label)) {
                    WideCapsule(text = presetName, noneText = none, leadingIcon = iconPack.resolve(MioIconKey.SettingsPreset))
                }
            },
        )
        item(
            onClick = onOpenTools,
            headlineContent = { Text(stringResource(R.string.automation_tools_label)) },
            supportingContent = {
                ConfigurationValue(stringResource(R.string.automation_tools_desc)) {
                    WideCapsule(text = toolsValue, noneText = none, leadingIcon = iconPack.resolve(MioIconKey.Tools))
                }
            },
        )
    }
}
