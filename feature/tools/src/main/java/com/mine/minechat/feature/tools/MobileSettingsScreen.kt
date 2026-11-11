package com.mine.minechat.feature.tools

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.repository.MobileAdbState
import com.mine.minechat.feature.tools.R
import org.koin.androidx.compose.koinViewModel

// Mobile use 设置页：无障碍分区（状态行 + 未启用「去启用」跳系统设置）+
// 视觉通道分区（M2：MediaProjection 截图授权——系统确认框由 app 壳 entry 承载，feature 不依赖 core:mobile）+
// ADB（Shizuku）分区（M3：三态状态行 + 未授权「授权」行）。
// 入口 = 本地工具 → Mobile use 详情右上角设置按钮；该组后续工具级配置都加在本页。
@Composable
fun MobileSettingsScreen(
    viewModel: MobileSettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEnableCaptureClick: () -> Unit = {},
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val captureReady by viewModel.captureReady.collectAsStateWithLifecycle()
    val adbState by viewModel.adbState.collectAsStateWithLifecycle()
    MobileSettingsContent(
        enabled = enabled,
        captureReady = captureReady,
        adbState = adbState,
        onBack = onBack,
        onEnableCaptureClick = onEnableCaptureClick,
        onRequestAdbPermission = viewModel::onRequestAdbPermission,
    )
}

@Composable
private fun MobileSettingsContent(
    enabled: Boolean,
    captureReady: Boolean,
    adbState: MobileAdbState,
    onBack: () -> Unit,
    onEnableCaptureClick: () -> Unit,
    onRequestAdbPermission: () -> Unit,
) {
    val context = LocalContext.current
    SettingsPage(title = stringResource(R.string.tools_mobile_settings_title), onBack = onBack) {
        Text(text = stringResource(R.string.tools_mobile_settings_accessibility_section))
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_accessibility_row)) },
                supportingContent = {
                    Text(stringResource(R.string.tools_mobile_settings_accessibility_desc))
                },
                trailingContent = {
                    Text(
                        text = stringResource(
                            if (enabled) {
                                R.string.tools_mobile_settings_accessibility_state_on
                            } else {
                                R.string.tools_mobile_settings_accessibility_state_off
                            },
                        ),
                        color = if (enabled) {
                            MaterialTheme.textColors.success
                        } else {
                            MaterialTheme.textColors.danger
                        },
                    )
                },
            )
            if (!enabled) {
                item(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    headlineContent = { Text(stringResource(R.string.tools_mobile_settings_accessibility_enable)) },
                    supportingContent = {
                        Text(stringResource(R.string.tools_mobile_settings_accessibility_enable_desc))
                    },
                    trailingContent = {
                        Icon(
                            imageVector = AppIcons.Chevron_Right,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    },
                )
            }
        }
        Text(text = stringResource(R.string.tools_mobile_settings_capture_section))
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_capture_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_capture_desc)) },
                trailingContent = {
                    Text(
                        text = stringResource(
                            if (captureReady) {
                                R.string.tools_mobile_settings_capture_state_on
                            } else {
                                R.string.tools_mobile_settings_capture_state_off
                            },
                        ),
                        color = if (captureReady) {
                            MaterialTheme.textColors.success
                        } else {
                            MaterialTheme.textColors.danger
                        },
                    )
                },
            )
            if (!captureReady) {
                item(
                    onClick = onEnableCaptureClick,
                    headlineContent = { Text(stringResource(R.string.tools_mobile_settings_capture_enable)) },
                    supportingContent = {
                        Text(stringResource(R.string.tools_mobile_settings_capture_enable_desc))
                    },
                    trailingContent = {
                        Icon(
                            imageVector = AppIcons.Chevron_Right,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    },
                )
            }
        }
        Text(text = stringResource(R.string.tools_mobile_settings_adb_section))
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_adb_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_adb_desc)) },
                trailingContent = {
                    val (label, color) = when (adbState) {
                        MobileAdbState.READY ->
                            R.string.tools_mobile_settings_adb_state_ready to MaterialTheme.textColors.success
                        MobileAdbState.UNAUTHORIZED ->
                            R.string.tools_mobile_settings_adb_state_unauthorized to MaterialTheme.textColors.warning
                        MobileAdbState.UNAVAILABLE ->
                            R.string.tools_mobile_settings_adb_state_unavailable to MaterialTheme.textColors.danger
                    }
                    Text(text = stringResource(label), color = color)
                },
            )
            if (adbState == MobileAdbState.UNAUTHORIZED) {
                item(
                    onClick = onRequestAdbPermission,
                    headlineContent = { Text(stringResource(R.string.tools_mobile_settings_adb_authorize)) },
                    supportingContent = {
                        Text(stringResource(R.string.tools_mobile_settings_adb_authorize_desc))
                    },
                    trailingContent = {
                        Icon(
                            imageVector = AppIcons.Chevron_Right,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MobileSettingsPreview() {
    MineChatTheme {
        MobileSettingsContent(
            enabled = false,
            captureReady = false,
            adbState = MobileAdbState.UNAVAILABLE,
            onBack = {},
            onEnableCaptureClick = {},
            onRequestAdbPermission = {},
        )
    }
}
