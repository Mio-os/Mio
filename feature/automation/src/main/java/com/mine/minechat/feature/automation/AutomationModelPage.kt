package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import org.koin.androidx.compose.koinViewModel

// 模型选择页（偏好设置 → 模型）：全局配置页同款——上面模型清单点选，下面一颗胶囊显示当前选中的模型。
@Composable
fun AutomationModelScreen(
    taskId: String,
    onBack: () -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    val models by viewModel.models.collectAsStateWithLifecycle()
    val follow = stringResource(R.string.automation_config_follow)

    TaskPage(taskId, stringResource(R.string.automation_model_page), viewModel, onBack) { task ->
        if (models.isEmpty()) {
            EmptyPickHint()
        } else {
            PickListCard(
                title = stringResource(R.string.automation_model_select),
                options = models.map { OptionPickerItem(it.id, it.displayName) },
                selectedId = task.modelId,
                followLabel = follow,
                onSelect = viewModel::setModel,
            )
        }
        ModelCapsule(
            modelName = models.firstOrNull { it.id == task.modelId }?.displayName,
            noneText = follow,
        )
    }
}
