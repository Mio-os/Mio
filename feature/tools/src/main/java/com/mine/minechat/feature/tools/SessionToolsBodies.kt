package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.SessionConfig
import org.koin.androidx.compose.koinViewModel

@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
    fallbackConfig: SessionConfig? = null,
) {
    val config by viewModel.config.collectAsState()
    val shown = config ?: fallbackConfig ?: SessionConfig()
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(enabledGroups = shown.localTools, onToggleTool = viewModel::onToggleTool)
    }
}
