package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.feature.settings.R

// 滑动两档从左到右：简洁 → 普通（简洁默认，居中）
private val SlideOrder = listOf(ChatHeaderStyle.Simple, ChatHeaderStyle.Normal)

/**
 * 「顶栏布局」二选一滑动胶囊（两档）：简洁 → 普通，简洁默认居中。
 * 拖拽 / 震动 / 吸附 / 缩放行为见 [SlideSelectChip]（四只胶囊共用基座）。
 */
@Composable
internal fun ChatHeaderStyleChip(
    current: ChatHeaderStyle,
    onSelect: (ChatHeaderStyle) -> Unit,
) {
    SlideSelectChip(
        order = SlideOrder,
        current = current,
        onSelect = onSelect,
        label = { style ->
            stringResource(
                when (style) {
                    ChatHeaderStyle.Simple -> R.string.settings_chat_header_simple
                    ChatHeaderStyle.Normal -> R.string.settings_chat_header_normal
                },
            )
        },
    )
}
