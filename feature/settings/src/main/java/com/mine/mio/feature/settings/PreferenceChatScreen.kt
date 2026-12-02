package com.mine.mio.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.feature.settings.component.ChatBehaviorGroup
import com.mine.mio.feature.settings.component.ChatDisplayGroup
import com.mine.mio.feature.settings.component.ChatRenderGroup
import org.koin.androidx.compose.koinViewModel

// 偏好·聊天子页：内容渲染 / 消息展示 / 聊天行为 三个分区
@Composable
fun PreferenceChatScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceChatScreenContent(
        uiState = uiState,
        onBack = onBack,
        onMarkdownToggle = viewModel::onMarkdownToggle,
        onLatexToggle = viewModel::onLatexToggle,
        onMermaidToggle = viewModel::onMermaidToggle,
        onHtmlToggle = viewModel::onHtmlToggle,
        onUserAvatarToggle = viewModel::onUserAvatarToggle,
        onAssistantHeaderSelect = viewModel::onAssistantHeaderSelect,
        onMessageBubbleToggle = viewModel::onMessageBubbleToggle,
        onDateTimeToggle = viewModel::onDateTimeToggle,
        onTokenStatsToggle = viewModel::onTokenStatsToggle,
        onAutoScrollToggle = viewModel::onAutoScrollToggle,
        onPinUserMessageToggle = viewModel::onPinUserMessageToggle,
        onHapticToggle = viewModel::onHapticToggle,
        onNavButtonToggle = viewModel::onNavButtonToggle,
    )
}

@Composable
private fun PreferenceChatScreenContent(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onMarkdownToggle: (Boolean) -> Unit,
    onLatexToggle: (Boolean) -> Unit,
    onMermaidToggle: (Boolean) -> Unit,
    onHtmlToggle: (Boolean) -> Unit,
    onUserAvatarToggle: (Boolean) -> Unit,
    onAssistantHeaderSelect: (AssistantHeaderDisplay) -> Unit,
    onMessageBubbleToggle: (Boolean) -> Unit,
    onDateTimeToggle: (Boolean) -> Unit,
    onTokenStatsToggle: (Boolean) -> Unit,
    onAutoScrollToggle: (Boolean) -> Unit,
    onPinUserMessageToggle: (Boolean) -> Unit,
    onHapticToggle: (Boolean) -> Unit,
    onNavButtonToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_chat),
        onBack = onBack,
    ) {
        ChatRenderGroup(
            markdown = uiState.markdown,
            latex = uiState.latex,
            mermaid = uiState.mermaid,
            html = uiState.html,
            onMarkdownToggle = onMarkdownToggle,
            onLatexToggle = onLatexToggle,
            onMermaidToggle = onMermaidToggle,
            onHtmlToggle = onHtmlToggle,
        )
        ChatDisplayGroup(
            userAvatar = uiState.userAvatar,
            assistantHeader = uiState.assistantHeader,
            messageBubble = uiState.messageBubble,
            dateTime = uiState.dateTime,
            tokenStats = uiState.tokenStats,
            onUserAvatarToggle = onUserAvatarToggle,
            onAssistantHeaderSelect = onAssistantHeaderSelect,
            onMessageBubbleToggle = onMessageBubbleToggle,
            onDateTimeToggle = onDateTimeToggle,
            onTokenStatsToggle = onTokenStatsToggle,
        )
        ChatBehaviorGroup(
            autoScroll = uiState.autoScroll,
            pinUserMessage = uiState.pinUserMessage,
            haptic = uiState.haptic,
            navButton = uiState.navButton,
            onAutoScrollToggle = onAutoScrollToggle,
            onPinUserMessageToggle = onPinUserMessageToggle,
            onHapticToggle = onHapticToggle,
            onNavButtonToggle = onNavButtonToggle,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceChatScreenPreview() {
    MioTheme {
        PreferenceChatScreenContent(
            uiState = SettingsUiState(),
            onBack = {},
            onMarkdownToggle = {},
            onLatexToggle = {},
            onMermaidToggle = {},
            onHtmlToggle = {},
            onUserAvatarToggle = {},
            onAssistantHeaderSelect = {},
            onMessageBubbleToggle = {},
            onDateTimeToggle = {},
            onTokenStatsToggle = {},
            onAutoScrollToggle = {},
            onPinUserMessageToggle = {},
            onHapticToggle = {},
            onNavButtonToggle = {},
        )
    }
}
