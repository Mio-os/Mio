package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.AutomationTask

// 任务子页公共骨架（偏好设置 / 模型 / 预设 / 工具四页共用）：
// 按 taskId 载入任务 → 首帧骨架 → 内容槽；标题由各页给。
@Composable
internal fun TaskPage(
    taskId: String,
    title: String,
    viewModel: AutomationTaskViewModel,
    onBack: () -> Unit,
    content: @Composable ColumnScope.(AutomationTask) -> Unit,
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val task by viewModel.task.collectAsStateWithLifecycle()
    val current = task
    if (current == null) {
        // 首帧（热流未到）/ 已被删：出页面骨架，不留空白
        SettingsPage(title = "", onBack = onBack) {}
        return
    }
    SettingsPage(title = title, onBack = onBack) { content(current) }
}

// 单选清单（模型 / 预设两页共用）：首行固定「跟随范围」（空 id = 不覆盖），选中项挂对勾。
@Composable
internal fun PickListCard(
    title: String,
    options: List<OptionPickerItem>,
    selectedId: String,
    followLabel: String,
    onSelect: (String) -> Unit,
) {
    CardGroup(title = { Text(title) }) {
        item(
            onClick = { onSelect("") },
            headlineContent = { Text(followLabel) },
            trailingContent = { if (selectedId.isBlank()) SelectedCheck() },
        )
        options.forEach { option ->
            item(
                onClick = { onSelect(option.id) },
                headlineContent = { Text(option.label) },
                trailingContent = { if (option.id == selectedId) SelectedCheck() },
            )
        }
    }
}

// 选中标记（清单行尾）
@Composable
private fun SelectedCheck() {
    Icon(
        imageVector = AppIcons.Settings_Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
    )
}

// 候选清单为空时的占位文案（模型 / 预设页共用）
@Composable
internal fun EmptyPickHint() {
    Text(
        text = stringResource(R.string.automation_pick_empty),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
