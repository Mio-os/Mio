package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.mine.minechat.core.designsystem.theme.Dimens

// 自动化任务工具页经 app 注入，开关回写任务，不展示资源绑定及配置管理。
@Composable
fun TaskToolsBody(
    localTools: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(enabledGroups = localTools, onToggleTool = onToggleTool, showAppConfig = false)
    }
}