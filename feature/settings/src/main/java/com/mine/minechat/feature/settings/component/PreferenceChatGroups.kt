package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.feature.settings.R

/**
 * 偏好·聊天子页的三个分区气泡：内容渲染（Markdown/公式/图表/HTML 五门）/
 * 消息展示（头像/气泡/时间/统计/折叠思考）/ 聊天行为（滚动/触觉/导航，三项仅落盘未接线）。
 * internal：仅本模块的 PreferenceChatScreenContent 消费。
 */

/** 内容渲染气泡：五门开关——markdown / latex / mermaid / 正文 html / 代码块 richHtml（后两门 = 富内容渲染 A/B 类路由门）。 */
@Composable
internal fun ChatRenderGroup(
    markdown: Boolean,
    latex: Boolean,
    mermaid: Boolean,
    html: Boolean,
    richHtml: Boolean,
    onMarkdownToggle: (Boolean) -> Unit,
    onLatexToggle: (Boolean) -> Unit,
    onMermaidToggle: (Boolean) -> Unit,
    onHtmlToggle: (Boolean) -> Unit,
    onRichHtmlToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_content_render)) }) {
        preferenceSwitch(R.string.settings_item_markdown, R.string.settings_item_markdown_desc, markdown, onMarkdownToggle)
        preferenceSwitch(R.string.settings_item_latex, R.string.settings_item_latex_desc, latex, onLatexToggle)
        preferenceSwitch(R.string.settings_item_mermaid, R.string.settings_item_mermaid_desc, mermaid, onMermaidToggle)
        preferenceSwitch(R.string.settings_item_html, R.string.settings_item_html_desc, html, onHtmlToggle)
        preferenceSwitch(R.string.settings_item_rich_html, R.string.settings_item_rich_html_desc, richHtml, onRichHtmlToggle)
    }
}

/** 消息展示气泡：两枚头像项相邻打头（助手头像为「助手/模型」二选一胶囊）+ 气泡 + 日期时间 + Token 统计 + 折叠思考。 */
@Composable
internal fun ChatDisplayGroup(
    userAvatar: Boolean,
    assistantHeader: AssistantHeaderDisplay,
    messageBubble: Boolean,
    dateTime: Boolean,
    tokenStats: Boolean,
    foldThinking: Boolean,
    onUserAvatarToggle: (Boolean) -> Unit,
    onAssistantHeaderSelect: (AssistantHeaderDisplay) -> Unit,
    onMessageBubbleToggle: (Boolean) -> Unit,
    onDateTimeToggle: (Boolean) -> Unit,
    onTokenStatsToggle: (Boolean) -> Unit,
    onFoldThinkingToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_message_display)) }) {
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

/** 聊天行为气泡：自动滚动 / 触觉反馈 / 消息导航按钮（三项均仅落盘、未接入交互逻辑，接线前拨动无效果）。 */
@Composable
internal fun ChatBehaviorGroup(
    autoScroll: Boolean,
    haptic: Boolean,
    navButton: Boolean,
    onAutoScrollToggle: (Boolean) -> Unit,
    onHapticToggle: (Boolean) -> Unit,
    onNavButtonToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_sub_chat_behavior)) }) {
        preferenceSwitch(R.string.settings_item_auto_scroll, R.string.settings_item_auto_scroll_desc, autoScroll, onAutoScrollToggle)
        preferenceSwitch(R.string.settings_item_haptic, R.string.settings_item_haptic_desc, haptic, onHapticToggle)
        preferenceSwitch(R.string.settings_item_nav_button, R.string.settings_item_nav_button_desc, navButton, onNavButtonToggle)
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatGroupsPreview() {
    MineChatTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            ChatRenderGroup(
                markdown = true,
                latex = true,
                mermaid = false,
                html = false,
                richHtml = false,
                onMarkdownToggle = {},
                onLatexToggle = {},
                onMermaidToggle = {},
                onHtmlToggle = {},
                onRichHtmlToggle = {},
            )
            ChatDisplayGroup(
                userAvatar = false,
                assistantHeader = AssistantHeaderDisplay.Assistant,
                messageBubble = true,
                dateTime = true,
                tokenStats = true,
                foldThinking = true,
                onUserAvatarToggle = {},
                onAssistantHeaderSelect = {},
                onMessageBubbleToggle = {},
                onDateTimeToggle = {},
                onTokenStatsToggle = {},
                onFoldThinkingToggle = {},
            )
            ChatBehaviorGroup(
                autoScroll = true,
                haptic = false,
                navButton = false,
                onAutoScrollToggle = {},
                onHapticToggle = {},
                onNavButtonToggle = {},
            )
        }
    }
}
