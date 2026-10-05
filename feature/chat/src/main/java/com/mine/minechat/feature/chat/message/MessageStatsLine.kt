package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.format.compactNumber
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessage
import java.util.Locale

// 统计行尺寸（版式源自 MR ChatMessageNerdLine；2026-09-17 用户拍板：图标 16 / 图标↔数字 2 / 项↔项 6）
// 2026-09-23 用户拍板只放宽横向：图标↔数字 2 → 4；项↔项 6 → 12 后回收为 8（纵向与气泡间距未动）
private val StatsIconSize = 16.dp
private val StatsRowPaddingH = 4.dp
private val StatsGap = 8.dp
private val StatsItemGap = 4.dp

private fun Float.oneDecimal(): String = "%.1f".format(Locale.US, this)

/*
 * token 缩写（k / m）已上提 core/designsystem/format/CompactNumber.kt（2026-09-22 两次法则：
 * 主页统计面板成为第二个消费方），本文件改为 import 共享实现，不再持私有副本。
 */

/**
 * 消息技术统计行（版式源自 MR ChatMessageNerdLine，展示按用户拍板改：纯数字无单位，图标自带语义）：
 * 输入 token（实心上）/ 命中缓存量（半实心上，仅 cachedTokens>0 时多出一项，与总量并列共 5 项）/
 * 输出 token（下）/ 速度 t/s / 耗时 s。k/m 缩写属数字本身，保留。
 * 无 [ChatMessage.usage] 或 [ChatMessage.finishedAt] 时留白（正文未落库 / 服务端不回 usage 时不出现）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MessageStatsLine(message: ChatMessage) {
    val usage = message.usage ?: return
    val finishedAt = message.finishedAt ?: return
    // 不透明度 50%：2026-09-18 用户拍板（0.25 太淡看不清 → 0.75 上机后偏浓 → 折中 0.5）
    val color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(StatsGap),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = StatsRowPaddingH),
    ) {
        // 输入总量常显实心上；命中缓存再并列多出一枚半实心上（缓存专用图标），不再二选一替换
        StatsItem(
            icon = AppIcons.Chat_TokenIn,
            text = usage.promptTokens.compactNumber(),
            color = color,
        )
        if (usage.cachedTokens > 0) {
            StatsItem(
                icon = AppIcons.Chat_TokenInCache,
                text = usage.cachedTokens.compactNumber(),
                color = color,
            )
        }
        StatsItem(
            icon = AppIcons.Chat_TokenOut,
            text = usage.completionTokens.compactNumber(),
            color = color,
        )
        val seconds = (finishedAt - message.createdAt) / 1000f
        if (seconds > 0f) {
            StatsItem(
                icon = AppIcons.Chat_Speed,
                text = (usage.completionTokens / seconds).oneDecimal(),
                color = color,
            )
            StatsItem(
                icon = AppIcons.Chat_Duration,
                text = seconds.oneDecimal(),
                color = color,
            )
        }
    }
}

@Composable
private fun StatsItem(
    icon: ImageVector,
    text: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StatsItemGap),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(StatsIconSize),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}