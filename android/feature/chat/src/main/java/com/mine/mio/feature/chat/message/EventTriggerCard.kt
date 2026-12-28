package com.mine.mio.feature.chat.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.ChatPartsDimens
import com.mine.mio.feature.chat.message.parts.RevealBox
import com.mine.mio.core.contentui.render.respectMessageSurface
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.mine.mio.core.designsystem.theme.mioSpacing

private val TriggerCornerRadius = 16.dp
// 展开正文高度封顶（TurnTrigger 卡 body max-height 240dp）：超出内部滚动
private val TriggerBodyMaxHeight = 240.dp
private val TriggerTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal fun triggerTitleResOf(source: String, receiptPlacement: ReceiptPlacement?): Int =
    when (source.trim().lowercase(Locale.ROOT)) {
        MessageSource.SCHEDULE -> R.string.event_trigger_schedule
        MessageSource.GOAL -> R.string.event_trigger_goal
        MessageSource.SUBAGENT -> when (receiptPlacement) {
            ReceiptPlacement.SAME_RUN -> R.string.event_trigger_subagent_same_run
            ReceiptPlacement.NEW_RUN -> R.string.event_trigger_subagent_new_run
            null -> R.string.event_trigger_subagent
        }
        MessageSource.JOB -> R.string.event_trigger_job
        MessageSource.EXTERNAL -> R.string.event_trigger_external
        MessageSource.MEMORY -> R.string.event_trigger_memory
        else -> R.string.event_trigger_default
    }

internal fun ChatMessage.triggerTitleRes(): Int = triggerTitleResOf(source, receiptPlacement)

// 事件来源 → 触发卡图标（AppIcons 自绘收口）。
internal fun triggerIconOf(source: String) = when (source.trim().lowercase(Locale.ROOT)) {
    MessageSource.SCHEDULE -> AppIcons.History
    MessageSource.GOAL -> AppIcons.Model_TagArrow
    MessageSource.SUBAGENT -> AppIcons.Agent
    MessageSource.JOB -> AppIcons.Chat_Duration
    MessageSource.EXTERNAL -> AppIcons.Open_External
    MessageSource.MEMORY -> AppIcons.Settings_Memory
    else -> AppIcons.History
}

// 触发卡正文 = 消息文本块原样拼接。
private fun triggerBody(parts: List<ChatMessagePart>): String =
    parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }

// 事件触发卡：非用户来源的唤醒消息渲染为全宽通知卡（图标+标题+时间），点开原位展开正文。
@Composable
internal fun EventTriggerCard(message: ChatMessage, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val anchor = LocalListAnchor.current
    val body = remember(message.id, message.parts) { triggerBody(message.parts) }
    val time = remember(message.createdAt) {
        TriggerTimeFormatter.format(Instant.ofEpochMilli(message.createdAt).atZone(ZoneId.systemDefault()))
    }
    val scrollState = rememberScrollState()
    val haze = config.hazeState
    val triggerShape = LocalMioStyleKit.current.shapes.shapeFor(TriggerCornerRadius)
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.FoldedBox, haze).respectMessageSurface()
    Surface(
        shape = triggerShape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳（同盒头卡写法）
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .surface(style, triggerShape, haze),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { if (!open) anchor?.enterReading(); open = !open },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.s),
            ) {
                Icon(
                    imageVector = triggerIconOf(message.source),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(ChatPartsDimens.stepIconSize),
                )
                Text(
                    text = stringResource(message.triggerTitleRes()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.weight(1f).padding(horizontal = Dimens.spacingS),
                )
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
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
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier
                        .padding(start = ChatPartsDimens.iconSlotWidth, end = MaterialTheme.mioSpacing.m, bottom = MaterialTheme.mioSpacing.compact)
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
    MioTheme {
        Column {
            EventTriggerCard(
                ChatMessage(
                    "e1", com.mine.mio.core.model.ChatRole.User,
                    listOf(ChatMessagePart.Text("[定时唤醒] 该整理今天的待办了")),
                    source = MessageSource.SCHEDULE,
                    createdAt = 1_700_000_000_000L,
                ),
                config = MessageDisplayConfig(),
            )
            EventTriggerCard(
                ChatMessage(
                    "e2", com.mine.mio.core.model.ChatRole.User,
                    listOf(ChatMessagePart.Text("【子代理报告 · a1】\n调研完成……")),
                    source = MessageSource.SUBAGENT,
                    receiptPlacement = ReceiptPlacement.SAME_RUN,
                    createdAt = 1_700_000_012_000L,
                ),
                config = MessageDisplayConfig(),
            )
        }
    }
}
