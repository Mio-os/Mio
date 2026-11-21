package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme

@Composable
fun PreferenceLayoutScreen(onBack: () -> Unit = {}) {
    SettingsPage(
        title = stringResource(R.string.settings_group_layout),
        onBack = onBack,
        contentScrollable = false,
    ) {}
}

@Preview(showBackground = true)
@Composable
private fun PreferenceLayoutScreenPreview() {
    MineChatTheme {
        PreferenceLayoutScreen()
    }
}
