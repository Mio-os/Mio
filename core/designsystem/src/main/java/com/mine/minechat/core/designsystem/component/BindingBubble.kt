package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 绑定气泡：**一条绑定 = 一个独立分区气泡**（分区小标题 + 卡内标题行 + 绑定名下挂宽胶囊 [WideCapsule]）。
 *
 * 全 App 绑定类交互同此一件（§1 两次法则上提：助手 Tavern 绑定页 / 聊天注入页 / 全局配置页三处消费，
 * feature 内不再留私有副本）：
 * - 点整行 = 打开选择弹层（见 [SingleOptionPickerDialog]）；
 * - **长按 = 解绑**（只在已绑定时挂，`onLongClick = null` 即不挂）——不做独立开关、不做多选，
 *   绑定的语义就是「榜上有名或没有」，「绑了但关掉」是聊天数据里没有的形态。
 *
 * [noneText] 为未绑定时的占位文字（次色），由调用方给（各 feature 的文案口径不同）。
 */
@Composable
fun BindingBubble(
    title: String,
    boundName: String?,
    noneText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    CardGroup(modifier = modifier, title = { Text(title) }) {
        item(
            onClick = onClick,
            onLongClick = onLongClick,
            headlineContent = { Text(title) },
            supportingContent = { WideCapsule(text = boundName, noneText = noneText) },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun BindingBubblePreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            BindingBubble(title = "预设", boundName = "角色扮演增强", noneText = "未绑定", onClick = {})
            BindingBubble(title = "世界书", boundName = null, noneText = "未绑定", onClick = {})
        }
    }
}
