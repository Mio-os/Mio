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
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel

/** 偏好·功能子页：网络（仅落盘、未接入功能逻辑）。 */
@Composable
fun PreferenceFunctionScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceFunctionScreenContent(
        httpBody = uiState.httpBody,
        onBack = onBack,
        onHttpBodyToggle = viewModel::onHttpBodyToggle,
    )
}

@Composable
private fun PreferenceFunctionScreenContent(
    httpBody: Boolean,
    onBack: () -> Unit,
    onHttpBodyToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_function),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_sub_network)) }) {
            preferenceSwitch(R.string.settings_item_http_body, R.string.settings_item_http_body_desc, httpBody, onHttpBodyToggle)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceFunctionScreenPreview() {
    MineChatTheme {
        PreferenceFunctionScreenContent(
            httpBody = false,
            onBack = {},
            onHttpBodyToggle = {},
        )
    }
}