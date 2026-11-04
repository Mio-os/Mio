package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.ChatPartsDimens
import com.mine.minechat.feature.chat.message.parts.RevealBox
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TriggerShape = RoundedCornerShape(16.dp)
// 展开正文高度封顶（对齐 DSH TurnTrigger 卡 body max-height 240px）：超出内部滚动
private val TriggerBodyMaxHeight = 240.dp
private val TriggerTimeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

/**
 * 事件来源 → 触发卡标题（strings）。**纯函数**（String → 资源 id），单测覆盖；
 * 未认识的 kind（未来新增 RunSource）回落通用「事件触发」，不炸不吞。
 */
internal fun triggerTitleRes(source: String): Int = when (source) {
    MessageSource.SCHEDULE -> R.string.event_trigger_schedule
    MessageSource.GOAL -> R.string.event_trigger_goal
    MessageSource.SUBAGENT -> R.string.event_trigger_subagent
    MessageSource.JOB -> R.string.event_trigger_job
    MessageSource.EXTERNAL -> R.string.event_trigger_external
    else -> R.string.event_trigger_default
}

/** 事件来源 → 触发卡图标（AppIcons 自绘收口；与标题同映射，仅组合期消费）。 */
private fun triggerIconOf(source: String) = when (source) {
    MessageSource.SCHEDULE -> AppIcons.History
    MessageSource.GOAL -> AppIcons.Model_TagArrow
    MessageSource.SUBAGENT -> AppIcons.Agent
    MessageSource.JOB -> AppIcons.Chat_Duration
    MessageSource.EXTERNAL -> AppIcons.Open_External
    else -> AppIcons.History
}

/** 触发卡正文 = 消息文本块原样拼接（模型所见即人所见，DSH ModelFacingContent 同款）。 */
private fun triggerBody(parts: List<ChatMessagePart>): String =
    parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }

/**
 * 事件触发卡（2026-11-04，DSH `turn-trigger` 对齐）：非用户来源的唤醒消息（定时/目标续跑/
 * 子代理回报/后台作业/外部调用）**不再伪装成用户气泡**——渲染为独立通知卡：图标 + 标题 +
 * 时间 + 点开原位展开正文（[RevealBox] 顶边钉死揭示，同思考卡动效纪律）。
 *
 * - 全宽通知条（不进左右气泡对齐），替代该消息行的全部气泡 chrome（无操作/统计/朗读行）；
 * - 表面走 `foldedBox` 槽（通知族卡，与盒头卡同面）：玻璃闸开 = 真·毛玻璃，关 = 颗粒质感，
 *   随「显示消息气泡」门同开同关（respectMessageSurface）；
 * - 首现天然小（一行 + 边距，守 ui-rules §3.9 首现条款）；展开/收起走 RevealBox 弹簧揭示。
 */
@Composable
internal fun EventTriggerCard(message: ChatMessage, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    // 展开正文 = 用户读位电平：流式中不会在下一 chunk 被 Pin 拽走；收起自动结束
    val listAnchor = LocalListAnchor.current
    rememberReadingToken(active = open, listAnchor = listAnchor)
    val body = remember(message.id, message.parts) { triggerBody(message.parts) }
    val time = remember(message.createdAt) { TriggerTimeFormat.format(Date(message.createdAt)) }
    val scrollState = rememberScrollState()
    val haze = config.hazeState
    val style = surfaceStylePack(config.glassBlur && haze != null).foldedBox.respectMessageSurface()
    Surface(
        shape = TriggerShape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳（同盒头卡写法）
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .surface(style, TriggerShape, haze)
            .clip(TriggerShape)
            .clickable { open = !open },
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = triggerIconOf(message.source),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(ChatPartsDimens.stepIconSize),
                )
                Text(
                    text = stringResource(triggerTitleRes(message.source)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Dimens.spacingS),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = Dimens.spacingS)
                        .size(ChatPartsDimens.stepIconSize)
                        .rotate(if (open) -90f else 90f),
                )
            }
            // 展开正文：原位揭示（顶边钉死）+ 封顶内部滚动（长回报不撑爆列表）
            RevealBox(visible = open) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = ChatPartsDimens.iconSlotWidth, end = 12.dp, bottom = 10.dp)
                        .heightIn(max = TriggerBodyMaxHeight)
                        .verticalScroll(scrollState),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EventTriggerCardPreview() {
    MineChatTheme {
        Column {
            EventTriggerCard(
                ChatMessage(
                    "e1", com.mine.minechat.core.model.ChatRole.User,
                    listOf(ChatMessagePart.Text("[定时唤醒] 该整理今天的待办了")),
                    source = MessageSource.SCHEDULE,
                    createdAt = 1_700_000_000_000L,
                ),
                config = MessageDisplayConfig(),
            )
            EventTriggerCard(
                ChatMessage(
                    "e2", com.mine.minechat.core.model.ChatRole.User,
                    listOf(ChatMessagePart.Text("【子代理报告 · a1】\n调研完成……")),
                    source = MessageSource.SUBAGENT,
                    createdAt = 1_700_000_012_000L,
                ),
                config = MessageDisplayConfig(),
            )
        }
    }
}
