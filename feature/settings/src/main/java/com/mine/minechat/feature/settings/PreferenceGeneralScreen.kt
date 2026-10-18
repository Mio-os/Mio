package com.mine.minechat.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel

/**
 * 偏好·通用子页：应用级行为开关。现仅「启动」分区一项——启动逻辑
 * （开 = 启动回到退出前会话，关 = 懒播种新聊天态，两态都不建空会话）。
 */
@Composable
fun PreferenceGeneralScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceGeneralScreenContent(
        restoreLastSession = uiState.restoreLastSession,
        onBack = onBack,
        onRestoreLastSessionToggle = viewModel::onRestoreLastSessionToggle,
    )
}

@Composable
private fun PreferenceGeneralScreenContent(
    restoreLastSession: Boolean,
    onBack: () -> Unit,
    onRestoreLastSessionToggle: (Boolean) -> Unit,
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
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceGeneralScreenPreview() {
    MineChatTheme {
        PreferenceGeneralScreenContent(
            restoreLastSession = true,
            onBack = {},
            onRestoreLastSessionToggle = {},
        )
    }
}
