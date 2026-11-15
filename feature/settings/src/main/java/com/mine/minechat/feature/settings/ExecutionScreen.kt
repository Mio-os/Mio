package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme

@Composable
fun ExecutionScreen(
    onBack: () -> Unit,
    onAutomationClick: () -> Unit,
    onFlowClick: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_execution), onBack = onBack) {
        CardGroup {
            settingsEntryItem(onClick = onAutomationClick, icon = AppIcons.Agent, headlineRes = R.string.settings_automation, supportingRes = R.string.settings_automation_desc)
            settingsEntryItem(onClick = onFlowClick, icon = AppIcons.Settings_Flow, headlineRes = R.string.settings_flow, supportingRes = R.string.settings_flow_desc)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ExecutionPreview() {
    MineChatTheme { ExecutionScreen({}, {}, {}) }
}
