package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.mine.mio.core.designsystem.theme.Dimens

// 自动化任务由宿主提供当前工具组及写入回调。
@Composable
fun TaskToolsBody(
    localTools: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(enabledGroups = localTools, onToggleTool = onToggleTool, showAppConfig = false)
    }
}