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
fun AssistantConfigScreen(
    onBack: () -> Unit,
    onAssistantClick: () -> Unit,
    onGlobalConfigClick: () -> Unit,
    onPresetClick: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_assistant_config), onBack = onBack) {
        CardGroup {
            settingsEntryItem(onClick = onAssistantClick, icon = AppIcons.Settings_Assistant, headlineRes = R.string.settings_section_assistant, supportingRes = R.string.settings_assistant_desc)
            settingsEntryItem(onClick = onGlobalConfigClick, icon = AppIcons.Settings_Config, headlineRes = R.string.settings_global_config, supportingRes = R.string.settings_global_config_desc)
            settingsEntryItem(onClick = onPresetClick, icon = AppIcons.Settings_Preset, headlineRes = R.string.settings_prompt_injection, supportingRes = R.string.settings_prompt_injection_desc)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantConfigPreview() {
    MineChatTheme { AssistantConfigScreen({}, {}, {}, {}) }
}
