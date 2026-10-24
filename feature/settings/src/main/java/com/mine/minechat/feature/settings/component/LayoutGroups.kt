package com.mine.minechat.feature.settings.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.feature.settings.R

/**
 * 布局子页·「主页面」分区气泡（2026-10-24 布局页首项）：
 * 顶栏布局（简洁 / 普通，滑动胶囊）+ 一行说明。
 * 后续主页面相关形态项（输入栏、侧边栏…）也进本气泡，仍由本文件持。
 *
 * 说明行钉死单行（2026-10-24 用户报障：原文案「简洁 = 悬浮圆按钮 / 普通 = 标题顶栏」22 字
 * 在尾部 88dp 胶囊挤压下折成两行）——文案压缩为「简洁=全屏 / 普通=顶栏」，
 * 并显式 `maxLines = 1` 兜住大字号 / 窄屏，避免再折行。
 */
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
