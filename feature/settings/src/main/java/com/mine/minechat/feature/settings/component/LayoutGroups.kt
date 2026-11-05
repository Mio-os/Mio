package com.mine.minechat.feature.settings.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.feature.settings.R

// 布局子页·「主页面」分区气泡：顶栏布局滑动胶囊 + 一行说明（说明钉死单行）
@Composable
internal fun LayoutHomePageGroup(
    chatHeaderStyle: ChatHeaderStyle,
    onChatHeaderStyleSelect: (ChatHeaderStyle) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.settings_sub_home_page)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_chat_header_style)) },
            supportingContent = {
                Text(
                    text = stringResource(R.string.settings_item_chat_header_style_desc),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingContent = {
                ChatHeaderStyleChip(current = chatHeaderStyle, onSelect = onChatHeaderStyleSelect)
            },
        )
    }
}
