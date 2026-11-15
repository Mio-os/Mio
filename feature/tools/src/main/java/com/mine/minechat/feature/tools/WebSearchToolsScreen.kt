package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WebSearchSettings
import com.mine.minechat.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel

@Composable
fun WebSearchToolsScreen(
    onBack: () -> Unit,
    onSettings: () -> Unit,
    viewModel: WebSearchListViewModel = koinViewModel(),
) {
    val settings by viewModel.state.collectAsStateWithLifecycle()
    WebSearchToolsContent(settings, onBack, onSettings)
}

@Composable
private fun WebSearchToolsContent(
    settings: WebSearchSettings?,
    onBack: () -> Unit,
    onSettings: () -> Unit,
) {
    val tools = settings?.available.orEmpty()
    SettingsPage(
        title = stringResource(R.string.tools_web_search),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onSettings) {
                Icon(
                    AppIcons.Settings_Preference,
                    stringResource(R.string.tools_local_settings),
                    Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) {
        if (settings != null && tools.isEmpty()) {
            Text(stringResource(R.string.tools_web_search_no_tools))
        }
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGroupItemSpacing)) {
            tools.forEach { tool ->
                key(tool.id) {
                    ToolDescriptionCard(
                        title = tool.toolName,
                        value = tool.toolDescription,
                        onValueChange = {},
                        label = stringResource(R.string.tools_local_tool_description_label),
                        readOnly = true,
                    )
                }
            }
        }
    }
}

@Preview
@Composable
private fun WebSearchToolsPreview() {
    MineChatTheme { WebSearchToolsContent(WebSearchSettings(), {}, {}) }
}
