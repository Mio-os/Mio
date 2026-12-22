package com.mine.mio.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.settings.component.AppUpdateCard
import com.mine.mio.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel

// 偏好·通用子页：应用级行为开关（启动逻辑与后台流体云实时通知）
@Composable
fun PreferenceGeneralScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceGeneralScreenContent(
        restoreLastSession = uiState.restoreLastSession,
        liveUpdateNotification = uiState.liveUpdateNotification,
        onBack = onBack,
        onRestoreLastSessionToggle = viewModel::onRestoreLastSessionToggle,
        onLiveUpdateNotificationToggle = viewModel::onLiveUpdateNotificationToggle,
    )
}

@Composable
private fun PreferenceGeneralScreenContent(
    restoreLastSession: Boolean,
    liveUpdateNotification: Boolean,
    onBack: () -> Unit,
    onRestoreLastSessionToggle: (Boolean) -> Unit,
    onLiveUpdateNotificationToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_general),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_sub_startup)) }) {
            preferenceSwitch(
                R.string.settings_item_startup_logic,
                R.string.settings_item_startup_logic_desc,
                restoreLastSession,
                onRestoreLastSessionToggle,
            )
        }
        CardGroup(title = { Text(stringResource(R.string.settings_sub_notification)) }) {
            preferenceSwitch(
                R.string.settings_item_live_update_notification,
                R.string.settings_item_live_update_notification_desc,
                liveUpdateNotification,
                onLiveUpdateNotificationToggle,
            )
        }
        AppUpdateCard()
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceGeneralScreenPreview() {
    MioTheme {
        PreferenceGeneralScreenContent(
            restoreLastSession = true,
            liveUpdateNotification = true,
            onBack = {},
            onRestoreLastSessionToggle = {},
            onLiveUpdateNotificationToggle = {},
        )
    }
}
