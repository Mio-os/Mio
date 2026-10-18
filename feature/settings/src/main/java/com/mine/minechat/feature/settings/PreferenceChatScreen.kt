package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.feature.settings.component.ChatBehaviorGroup
import com.mine.minechat.feature.settings.component.ChatDisplayGroup
import com.mine.minechat.feature.settings.component.ChatRenderGroup
import org.koin.androidx.compose.koinViewModel

/**
 * 偏好·聊天子页：作用于消息与会话的三分区——内容渲染（五门）/ 消息展示（六项）/
 * 聊天行为（三项，仅落盘未接线）。2026-10-18 偏好重排：原「渲染」「展示」两整组与
 * 原「交互」页前三项并页，原三页撤销。
 */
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
        onRichHtmlToggle = viewModel::onRichHtmlToggle,
        onUserAvatarToggle = viewModel::onUserAvatarToggle,
        onAssistantHeaderSelect = viewModel::onAssistantHeaderSelect,
        onMessageBubbleToggle = viewModel::onMessageBubbleToggle,
        onDateTimeToggle = viewModel::onDateTimeToggle,
        onTokenStatsToggle = viewModel::onTokenStatsToggle,
        onFoldThinkingToggle = viewModel::onFoldThinkingToggle,
        onAutoScrollToggle = viewModel::onAutoScrollToggle,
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
    onRichHtmlToggle: (Boolean) -> Unit,
    onUserAvatarToggle: (Boolean) -> Unit,
    onAssistantHeaderSelect: (AssistantHeaderDisplay) -> Unit,
    onMessageBubbleToggle: (Boolean) -> Unit,
    onDateTimeToggle: (Boolean) -> Unit,
    onTokenStatsToggle: (Boolean) -> Unit,
    onFoldThinkingToggle: (Boolean) -> Unit,
    onAutoScrollToggle: (Boolean) -> Unit,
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
            richHtml = uiState.richHtml,
            onMarkdownToggle = onMarkdownToggle,
            onLatexToggle = onLatexToggle,
            onMermaidToggle = onMermaidToggle,
            onHtmlToggle = onHtmlToggle,
            onRichHtmlToggle = onRichHtmlToggle,
        )
        ChatDisplayGroup(
            userAvatar = uiState.userAvatar,
            assistantHeader = uiState.assistantHeader,
            messageBubble = uiState.messageBubble,
            dateTime = uiState.dateTime,
            tokenStats = uiState.tokenStats,
            foldThinking = uiState.foldThinking,
            onUserAvatarToggle = onUserAvatarToggle,
            onAssistantHeaderSelect = onAssistantHeaderSelect,
            onMessageBubbleToggle = onMessageBubbleToggle,
            onDateTimeToggle = onDateTimeToggle,
            onTokenStatsToggle = onTokenStatsToggle,
            onFoldThinkingToggle = onFoldThinkingToggle,
        )
        ChatBehaviorGroup(
            autoScroll = uiState.autoScroll,
            haptic = uiState.haptic,
            navButton = uiState.navButton,
            onAutoScrollToggle = onAutoScrollToggle,
            onHapticToggle = onHapticToggle,
            onNavButtonToggle = onNavButtonToggle,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceChatScreenPreview() {
    MineChatTheme {
        PreferenceChatScreenContent(
            uiState = SettingsUiState(),
            onBack = {},
            onMarkdownToggle = {},
            onLatexToggle = {},
            onMermaidToggle = {},
            onHtmlToggle = {},
            onRichHtmlToggle = {},
            onUserAvatarToggle = {},
            onAssistantHeaderSelect = {},
            onMessageBubbleToggle = {},
            onDateTimeToggle = {},
            onTokenStatsToggle = {},
            onFoldThinkingToggle = {},
            onAutoScrollToggle = {},
            onHapticToggle = {},
            onNavButtonToggle = {},
        )
    }
}
