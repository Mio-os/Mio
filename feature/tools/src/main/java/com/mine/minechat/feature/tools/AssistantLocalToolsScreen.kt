package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import org.koin.androidx.compose.koinViewModel

@Composable
fun AssistantLocalToolsScreen(
    assistantId: String,
    viewModel: AssistantLocalToolsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    SettingsPage(title = stringResource(R.string.tools_local_title), onBack = onBack) {
        config?.let {
            ToolToggleSections(enabledGroups = it.localTools, onToggleTool = viewModel::onToggleTool)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantLocalToolsPreview() {
    MineChatTheme {
        SettingsPage(title = stringResource(R.string.tools_local_title), onBack = {}) {
            ToolToggleSections(
                enabledGroups = listOf(MOEGIRL_TOOL_ID, WEBGRAB_TOOL_ID),
                onToggleTool = { _, _ -> },
            )
        }
    }
}
