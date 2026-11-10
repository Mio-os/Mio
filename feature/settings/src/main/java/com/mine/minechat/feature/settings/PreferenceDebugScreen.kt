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

// 偏好·调试子页：网络调试开关 + 材质编辑器内部入口（正规化后编辑器不再面向用户）
@Composable
fun PreferenceDebugScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onMaterialClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceDebugScreenContent(
        httpBody = uiState.httpBody,
        onBack = onBack,
        onHttpBodyToggle = viewModel::onHttpBodyToggle,
        onMaterialClick = onMaterialClick,
    )
}

@Composable
private fun PreferenceDebugScreenContent(
    httpBody: Boolean,
    onBack: () -> Unit,
    onHttpBodyToggle: (Boolean) -> Unit,
    onMaterialClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_debug),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_sub_network)) }) {
            preferenceSwitch(R.string.settings_item_http_body, R.string.settings_item_http_body_desc, httpBody, onHttpBodyToggle)
        }
        CardGroup {
            item(
                onClick = onMaterialClick,
                headlineContent = { Text(stringResource(R.string.settings_material_editor)) },
                supportingContent = { Text(stringResource(R.string.settings_material_editor_desc)) },
            )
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
            onMaterialClick = {},
        )
    }
}
