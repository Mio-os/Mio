package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.SessionConfig

@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel,
    fallbackConfig: SessionConfig? = null,
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val shown = config ?: fallbackConfig ?: SessionConfig()
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(enabledGroups = shown.localTools, onToggleTool = viewModel::onToggleTool)
    }
}
