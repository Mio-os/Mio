package com.mine.minechat.feature.settings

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

/**
 * 偏好·交互子页：自动滚动 / 触觉反馈 / 消息导航按钮（仅落盘、未接入交互逻辑）
 * + 独立气泡「启动逻辑」（2026-09-21 已接入：开 = 启动回到退出前会话，关 = 懒播种新聊天态）。
 */
@Composable
fun PreferenceInteractionScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceInteractionScreenContent(
        autoScroll = uiState.autoScroll,
        haptic = uiState.haptic,
        navButton = uiState.navButton,
        restoreLastSession = uiState.restoreLastSession,
        onBack = onBack,
        onAutoScrollToggle = viewModel::onAutoScrollToggle,
        onHapticToggle = viewModel::onHapticToggle,
        onNavButtonToggle = viewModel::onNavButtonToggle,
        onRestoreLastSessionToggle = viewModel::onRestoreLastSessionToggle,
    )
}

@Composable
private fun PreferenceInteractionScreenContent(
    autoScroll: Boolean,
    haptic: Boolean,
    navButton: Boolean,
    restoreLastSession: Boolean,
    onBack: () -> Unit,
    onAutoScrollToggle: (Boolean) -> Unit,
    onHapticToggle: (Boolean) -> Unit,
    onNavButtonToggle: (Boolean) -> Unit,
    onRestoreLastSessionToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_interaction),
        onBack = onBack,
    ) {
        CardGroup {
            preferenceSwitch(R.string.settings_item_auto_scroll, R.string.settings_item_auto_scroll_desc, autoScroll, onAutoScrollToggle)
            preferenceSwitch(R.string.settings_item_haptic, R.string.settings_item_haptic_desc, haptic, onHapticToggle)
            preferenceSwitch(R.string.settings_item_nav_button, R.string.settings_item_nav_button_desc, navButton, onNavButtonToggle)
        }
        // 启动逻辑：独立气泡（与上方「仅落盘未接入」三项语义分组不同，此行已接入启动恢复链）
        CardGroup {
            preferenceSwitch(R.string.settings_item_startup_logic, R.string.settings_item_startup_logic_desc, restoreLastSession, onRestoreLastSessionToggle)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceInteractionScreenPreview() {
    MineChatTheme {
        PreferenceInteractionScreenContent(
            autoScroll = true,
            haptic = false,
            navButton = false,
            restoreLastSession = true,
            onBack = {},
            onAutoScrollToggle = {},
            onHapticToggle = {},
            onNavButtonToggle = {},
            onRestoreLastSessionToggle = {},
        )
    }
}