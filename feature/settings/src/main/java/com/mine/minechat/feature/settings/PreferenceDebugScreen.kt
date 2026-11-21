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

// 偏好·调试子页：网络调试开关（HTTP 响应体记录），写入即同步到拦截器
@Composable
fun PreferenceDebugScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceDebugScreenContent(
        httpBody = uiState.httpBody,
        onBack = onBack,
        onHttpBodyToggle = viewModel::onHttpBodyToggle,
    )
}

@Composable
private fun PreferenceDebugScreenContent(
    httpBody: Boolean,
    onBack: () -> Unit,
    onHttpBodyToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_debug),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_sub_network)) }) {
            preferenceSwitch(R.string.settings_item_http_body, R.string.settings_item_http_body_desc, httpBody, onHttpBodyToggle)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceDebugScreenPreview() {
    MineChatTheme {
        PreferenceDebugScreenContent(
            httpBody = false,
            onBack = {},
            onHttpBodyToggle = {},
        )
    }
}
