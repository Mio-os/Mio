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
fun ModelServicesScreen(
    onBack: () -> Unit,
    onProviderClick: () -> Unit,
    onVoiceClick: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_model_services), onBack = onBack) {
        CardGroup {
            settingsEntryItem(onClick = onProviderClick, icon = AppIcons.Settings_Model, headlineRes = R.string.settings_provider, supportingRes = R.string.settings_provider_desc)
            settingsEntryItem(onClick = onVoiceClick, icon = AppIcons.Settings_Voice, headlineRes = R.string.settings_voice, supportingRes = R.string.settings_voice_desc)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ModelServicesPreview() {
    MineChatTheme { ModelServicesScreen({}, {}, {}) }
}
