package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.feature.settings.R

// 偏好·聊天子页的三个分区气泡：内容渲染 / 消息展示 / 聊天行为（仅本模块消费）

@Composable
internal fun ChatRenderGroup(
    markdown: Boolean,
    latex: Boolean,
    mermaid: Boolean,
    html: Boolean,
    onMarkdownToggle: (Boolean) -> Unit,
    onLatexToggle: (Boolean) -> Unit,
    onMermaidToggle: (Boolean) -> Unit,
    onHtmlToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_content_render)) }) {
        preferenceSwitch(R.string.settings_item_markdown, R.string.settings_item_markdown_desc, markdown, onMarkdownToggle)
        preferenceSwitch(R.string.settings_item_latex, R.string.settings_item_latex_desc, latex, onLatexToggle)
        preferenceSwitch(R.string.settings_item_mermaid, R.string.settings_item_mermaid_desc, mermaid, onMermaidToggle)
        preferenceSwitch(R.string.settings_item_html, R.string.settings_item_html_desc, html, onHtmlToggle)
    }
}

// 消息展示气泡：头像（助手头像二选一胶囊）+ 气泡 + 日期时间 + Token 统计
@Composable
internal fun ChatDisplayGroup(
    userAvatar: Boolean,
    assistantHeader: AssistantHeaderDisplay,
    messageBubble: Boolean,
    dateTime: Boolean,
    tokenStats: Boolean,
    onUserAvatarToggle: (Boolean) -> Unit,
    onAssistantHeaderSelect: (AssistantHeaderDisplay) -> Unit,
    onMessageBubbleToggle: (Boolean) -> Unit,
    onDateTimeToggle: (Boolean) -> Unit,
    onTokenStatsToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_message_display)) }) {
        preferenceSwitch(R.string.settings_item_user_avatar, R.string.settings_item_user_avatar_desc, userAvatar, onUserAvatarToggle)
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_assistant_avatar)) },
            supportingContent = { Text(stringResource(R.string.settings_item_assistant_avatar_desc)) },
            trailingContent = { AssistantHeaderChip(current = assistantHeader, onSelect = onAssistantHeaderSelect) },
            onClick = {
                val entries = AssistantHeaderDisplay.entries
                onAssistantHeaderSelect(entries[(entries.indexOf(assistantHeader) + 1) % entries.size])
            },
        )
        preferenceSwitch(R.string.settings_item_message_bubble, R.string.settings_item_message_bubble_desc, messageBubble, onMessageBubbleToggle)
        preferenceSwitch(R.string.settings_item_datetime, R.string.settings_item_datetime_desc, dateTime, onDateTimeToggle)
        preferenceSwitch(R.string.settings_item_token_stats, R.string.settings_item_token_stats_desc, tokenStats, onTokenStatsToggle)
    }
}

// 聊天行为气泡：自动滚动 / 用户消息置顶 / 触觉反馈 / 消息导航按钮
@Composable
internal fun ChatBehaviorGroup(
    autoScroll: Boolean,
    pinUserMessage: Boolean,
    haptic: Boolean,
    navButton: Boolean,
    onAutoScrollToggle: (Boolean) -> Unit,
    onPinUserMessageToggle: (Boolean) -> Unit,
    onHapticToggle: (Boolean) -> Unit,
    onNavButtonToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_chat_behavior)) }) {
        preferenceSwitch(R.string.settings_item_auto_scroll, R.string.settings_item_auto_scroll_desc, autoScroll, onAutoScrollToggle)
        preferenceSwitch(R.string.settings_item_pin_user_message, R.string.settings_item_pin_user_message_desc, pinUserMessage, onPinUserMessageToggle)
        preferenceSwitch(R.string.settings_item_haptic, R.string.settings_item_haptic_desc, haptic, onHapticToggle)
        preferenceSwitch(R.string.settings_item_nav_button, R.string.settings_item_nav_button_desc, navButton, onNavButtonToggle)
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatGroupsPreview() {
    MioTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            ChatRenderGroup(
                markdown = true,
                latex = true,
                mermaid = false,
                html = false,
                onMarkdownToggle = {},
                onLatexToggle = {},
                onMermaidToggle = {},
                onHtmlToggle = {},
            )
            ChatDisplayGroup(
                userAvatar = false,
                assistantHeader = AssistantHeaderDisplay.Assistant,
                messageBubble = true,
                dateTime = true,
                tokenStats = true,
                onUserAvatarToggle = {},
                onAssistantHeaderSelect = {},
                onMessageBubbleToggle = {},
                onDateTimeToggle = {},
                onTokenStatsToggle = {},
            )
            ChatBehaviorGroup(
                autoScroll = true,
                pinUserMessage = false,
                haptic = false,
                navButton = false,
                onAutoScrollToggle = {},
                onPinUserMessageToggle = {},
                onHapticToggle = {},
                onNavButtonToggle = {},
            )
        }
    }
}
