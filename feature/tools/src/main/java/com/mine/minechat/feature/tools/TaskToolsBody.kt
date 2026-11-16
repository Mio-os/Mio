package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.SessionConfig

// 自动化任务工具页经 app 注入，开关回写任务，不展示资源绑定及配置管理。
@Composable
fun TaskToolsBody(
    localTools: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val config = SessionConfig(localTools = localTools)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(config = config, onToggleTool = onToggleTool, showAppConfig = false)
    }
}