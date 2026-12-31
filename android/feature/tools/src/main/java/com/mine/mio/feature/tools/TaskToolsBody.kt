package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 自动化任务由宿主提供当前工具组及写入回调。
@Composable
fun TaskToolsBody(
    localTools: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l)) {
        ToolToggleSections(enabledGroups = localTools, onToggleTool = onToggleTool, showAppConfig = false)
    }
}