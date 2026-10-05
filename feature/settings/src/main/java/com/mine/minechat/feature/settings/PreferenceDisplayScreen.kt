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
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.AssistantHeaderChip
import com.mine.minechat.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel

/** 偏好·展示子页：头像 / 气泡 / 日期时间 / Token 统计 / 折叠思考（展示组已接入 chat 渲染）。 */
@Composable
fun PreferenceDisplayScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceDisplayScreenContent(
        userAvatar = uiState.userAvatar,
        assistantHeader = uiState.assistantHeader,
        messageBubble = uiState.messageBubble,
        dateTime = uiState.dateTime,
        tokenStats = uiState.tokenStats,
        foldThinking = uiState.foldThinking,
        onBack = onBack,
        onUserAvatarToggle = viewModel::onUserAvatarToggle,
        onAssistantHeaderSelect = viewModel::onAssistantHeaderSelect,
        onMessageBubbleToggle = viewModel::onMessageBubbleToggle,
        onDateTimeToggle = viewModel::onDateTimeToggle,
        onTokenStatsToggle = viewModel::onTokenStatsToggle,
        onFoldThinkingToggle = viewModel::onFoldThinkingToggle,
    )
}

@Composable
private fun PreferenceDisplayScreenContent(
    userAvatar: Boolean,
    assistantHeader: AssistantHeaderDisplay,
    messageBubble: Boolean,
    dateTime: Boolean,
    tokenStats: Boolean,
    foldThinking: Boolean,
    onBack: () -> Unit,
    onUserAvatarToggle: (Boolean) -> Unit,
    onAssistantHeaderSelect: (AssistantHeaderDisplay) -> Unit,
    onMessageBubbleToggle: (Boolean) -> Unit,
    onDateTimeToggle: (Boolean) -> Unit,
    onTokenStatsToggle: (Boolean) -> Unit,
    onFoldThinkingToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_display),
        onBack = onBack,
    ) {
        CardGroup {
            // 两枚头像项相邻打头，归一后的「显示消息气泡」紧随其后（原用户/助手气泡双开关已并为一行）
            preferenceSwitch(R.string.settings_item_user_avatar, R.string.settings_item_user_avatar_desc, userAvatar, onUserAvatarToggle)
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_assistant_avatar)) },
                supportingContent = { Text(stringResource(R.string.settings_item_assistant_avatar_desc)) },
                trailingContent = { AssistantHeaderChip(current = assistantHeader, onSelect = onAssistantHeaderSelect) },
            )
            preferenceSwitch(R.string.settings_item_message_bubble, R.string.settings_item_message_bubble_desc, messageBubble, onMessageBubbleToggle)
            preferenceSwitch(R.string.settings_item_datetime, R.string.settings_item_datetime_desc, dateTime, onDateTimeToggle)
            preferenceSwitch(R.string.settings_item_token_stats, R.string.settings_item_token_stats_desc, tokenStats, onTokenStatsToggle)
            preferenceSwitch(R.string.settings_item_fold_thinking, R.string.settings_item_fold_thinking_desc, foldThinking, onFoldThinkingToggle)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceDisplayScreenPreview() {
    MineChatTheme {
        PreferenceDisplayScreenContent(
            userAvatar = false,
            assistantHeader = AssistantHeaderDisplay.Assistant,
            messageBubble = true,
            dateTime = true,
            tokenStats = true,
            foldThinking = true,
            onBack = {},
            onUserAvatarToggle = {},
            onAssistantHeaderSelect = {},
            onMessageBubbleToggle = {},
            onDateTimeToggle = {},
            onTokenStatsToggle = {},
            onFoldThinkingToggle = {},
        )
    }
}