package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel
import com.mine.mio.core.designsystem.theme.mioIcons

@Composable
fun WebSearchToolsScreen(
    onBack: () -> Unit,
    onSettings: () -> Unit,
    viewModel: WebSearchListViewModel = koinViewModel(),
    descriptionViewModel: LocalToolsDetailViewModel = koinViewModel(),
) {
    val settings by viewModel.state.collectAsStateWithLifecycle()
    val overrides by descriptionViewModel.overrides.collectAsStateWithLifecycle()
    WebSearchToolsContent(settings, overrides, onBack, onSettings, descriptionViewModel::onDescriptionChange)
}

@Composable
private fun WebSearchToolsContent(
    settings: WebSearchSettings?,
    overrides: Map<String, String>,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onDescriptionChange: (String, String) -> Unit,
) {
    val tools = settings?.available.orEmpty()
    SettingsPage(
        title = stringResource(R.string.tools_web_search),
        onBack = onBack,
        contentScrollable = tools.isNotEmpty(),
        topBarActions = {
            MioIconButton(onClick = onSettings) {
                Icon(
                    LocalMioIconPack.current.resolve(MioIconKey.HomeSettings),
                    stringResource(R.string.tools_local_settings),
                    Modifier.size(MaterialTheme.mioIcons.lg),
                )
            }
        },
    ) {
        if (tools.isEmpty()) {
            if (settings != null) EmptyStateHint(stringResource(R.string.tools_web_search_no_tools), Modifier.fillMaxSize())
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing)) {
                tools.forEach { tool ->
                    key(tool.id) {
                        ToolDescriptionCard(
                            title = tool.toolName,
                            value = overrides[tool.toolName] ?: tool.toolDescription,
                            onValueChange = { onDescriptionChange(tool.toolName, it) },
                            label = stringResource(R.string.tools_local_tool_description_label),
                        )
                    }
                }
            }
        }
    }
}

@Preview
@Composable
private fun WebSearchToolsPreview() {
    MioTheme { WebSearchToolsContent(WebSearchSettings(), emptyMap(), {}, {}, { _, _ -> }) }
}
