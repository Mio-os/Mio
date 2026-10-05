package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AvatarCircle
import com.mine.minechat.core.designsystem.component.BrandIcon
import com.mine.minechat.core.model.AssistantHeaderDisplay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 消息头部头像直径（与助手头像一致 32dp）
private val HeaderAvatarSize = 32.dp
// 头像与名称列间距
private val HeaderAvatarGap = 8.dp
// 模型 logo 在圆形底内的内缩（留白，避免 logo 贴边）
private val ModelLogoInset = 8.dp

// 全消息列表共享的日期格式（UI 线程单例，线程安全无虞）
private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

/**
 * 消息头部行：头像 + 名称（上）+ 日期时间（下，随「显示日期和时间」开关）。
 * - 助手：头像在左、名称/时间列在右；头像内容由「助手头像显示」二选一决定（助手头像 or 模型 logo）。
 * - 用户：名称/时间列在左、头像在右；整行由「显示用户头像」开关控制显隐。
 * [surging]=true（流式生成中的末尾助手消息且涌动开关开）时头像轮廓为旋转六瓣花边，见 [rememberAvatarSurgeShape]。
 * [createdAt] <= 0（未落时间戳）时不显示时间。
 */
@Composable
internal fun MessageHeader(
    isUser: Boolean,
    config: MessageDisplayConfig,
    createdAt: Long,
    surging: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // 用户侧：头像开关关闭则整行不显示；助手侧：始终显示（二选一只换头像内容）
    if (isUser && !config.userAvatar) return

    val timeText = if (config.dateTime && createdAt > 0L) formatDateTime(createdAt) else null

    if (!isUser) {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            AssistantHeaderAvatar(config = config, surging = surging)
            HeaderTextColumn(
                name = when (config.assistantHeader) {
                    AssistantHeaderDisplay.Assistant -> config.assistantName
                    AssistantHeaderDisplay.Model -> config.modelName
                },
                timeText = timeText,
                modifier = Modifier.padding(start = HeaderAvatarGap),
            )
        }
    } else {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            HeaderTextColumn(
                name = config.userName,
                timeText = timeText,
                alignEnd = true,
                modifier = Modifier,
            )
            Spacer(Modifier.width(HeaderAvatarGap))
            AvatarCircle(
                text = config.userName.trim().take(1).ifEmpty { "M" },
                image = config.userAvatarImage.takeIf { it.isNotBlank() },
                size = HeaderAvatarSize,
            )
        }
    }
}

/** 名称 + 时间的竖排列；[alignEnd] 为用户侧（文本右对齐）时置 true。 */
@Composable
private fun HeaderTextColumn(
    name: String,
    timeText: String?,
    alignEnd: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        Text(
            text = name.ifBlank { " " },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (timeText != null) {
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
    }
}

/**
 * 助手消息头部头像：二选一 —— 助手头像（AvatarCircle，支持真实图 + 首字回落）或 模型品牌 logo（圆底内缩）；[surging] 时轮廓随花边旋转涌动。
 *
 * ⚠ 重点教训（2026-09-21 花边定格事故·真根因）：[surging] 翻转用 [key] **整体重建头像节点**。
 * 真根因不在重组链（埋点实证：完成瞬间 list→item→header→shape 四层全重组到 circle=true），
 * 而在渲染层——item 缓存绘制路径下**纯 clip outline 变更不触发重绘**：生成期花边靠 chunk 文本 /
 * 思考计时器的内容重绘「顺带」刷新，生成结束再无内容变化 → 花边→圆这最后一次 outline 变更
 * 永不上屏，定格最后一帧（后续任何强迫整项重绘的事件如滚动才会「自愈」回圆）。
 * key(surging) 翻转即换新节点，首绘必带正确 outline，对失效缺陷免疫；生成期 key 恒 true 不重建。
 */
@Composable
private fun AssistantHeaderAvatar(config: MessageDisplayConfig, surging: Boolean) {
    val shape = rememberAvatarSurgeShape(surging)
    key(surging) {
        when (config.assistantHeader) {
            AssistantHeaderDisplay.Assistant -> AvatarCircle(
                text = config.assistantName.trim().take(1).ifEmpty { "A" },
                image = config.assistantAvatarImage.takeIf { it.isNotBlank() },
                size = HeaderAvatarSize,
                shape = shape,
            )
            AssistantHeaderDisplay.Model -> Box(
                modifier = Modifier
                    .size(HeaderAvatarSize)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceBright),
                contentAlignment = Alignment.Center,
            ) {
                BrandIcon(
                    name = config.modelName,
                    modifier = Modifier.size(HeaderAvatarSize - ModelLogoInset),
                )
            }
        }
    }
}

/** 毫秒时间戳 → `yyyy-MM-dd HH:mm:ss`（24 小时制，本地时区）。 */
private fun formatDateTime(timestamp: Long): String = dateTimeFormat.format(Date(timestamp))