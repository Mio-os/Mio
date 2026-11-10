package com.mine.minechat.feature.automation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import org.koin.androidx.compose.koinViewModel

// 任务工具页（详情「配置 → 工具」→ 本页）：正文 = feature:tools 的六分区 TaskToolsBody，
// 经 app 薄壳 slot 注入（禁止 feature 互依赖）；开关写 task.toolGroups（开 = 常驻，关 = 沉池靠 search_tools 揭示）。
@Composable
fun AutomationToolsScreen(
    taskId: String,
    onBack: () -> Unit = {},
    sections: @Composable (localTools: List<String>, onToggleTool: (String, Boolean) -> Unit) -> Unit,
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val task by viewModel.task.collectAsStateWithLifecycle()
    val current = task
    if (current == null) {
        // 首帧（热流未到）/ 已被删：出页面骨架，不留空白
        SettingsPage(title = "", onBack = onBack) {}
        return
    }
    SettingsPage(title = stringResource(R.string.automation_tools_label), onBack = onBack) {
        sections(current.toolGroups, viewModel::toggleToolGroup)
    }
}