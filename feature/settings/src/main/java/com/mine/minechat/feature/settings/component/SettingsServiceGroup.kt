package com.mine.minechat.feature.settings.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R

@Composable
internal fun SettingsServiceGroup(onModelServicesClick: () -> Unit) {
    CardGroup {
        settingsEntryItem(
            onClick = onModelServicesClick,
            icon = AppIcons.Settings_Model,
            headlineRes = R.string.settings_model_services,
            supportingRes = R.string.settings_model_services_desc,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsServiceGroupPreview() {
    MineChatTheme { SettingsServiceGroup {} }
}
