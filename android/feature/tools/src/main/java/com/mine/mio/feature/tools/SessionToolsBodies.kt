package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.SessionConfig
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel,
    fallbackConfig: SessionConfig? = null,
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    val shown = config ?: fallbackConfig ?: SessionConfig()
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l)) {
        ToolToggleSections(enabledGroups = shown.localTools, onToggleTool = viewModel::onToggleTool)
    }
}
