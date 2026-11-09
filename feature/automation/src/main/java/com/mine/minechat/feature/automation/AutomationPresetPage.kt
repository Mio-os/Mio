package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.WideCapsule
import org.koin.androidx.compose.koinViewModel

// 预设选择页（偏好设置 → 预设）：全局配置页同款——上面预设清单点选，下面一颗胶囊显示当前预设。
@Composable
fun AutomationPresetScreen(
    taskId: String,
    onBack: () -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val follow = stringResource(R.string.automation_config_follow)

    TaskPage(taskId, stringResource(R.string.automation_preset_page), viewModel, onBack) { task ->
        if (presets.isEmpty()) {
            EmptyPickHint()
        } else {
            PickListCard(
                title = stringResource(R.string.automation_preset_select),
                options = presets.map { OptionPickerItem(it.id, it.name) },
                selectedId = task.presetId,
                followLabel = follow,
                onSelect = viewModel::setPreset,
            )
        }
        WideCapsule(
            text = presets.firstOrNull { it.id == task.presetId }?.name,
            noneText = follow,
        )
    }
}
