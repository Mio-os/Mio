package com.mine.mio.feature.chat.message.parts

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.pressScale
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R

internal const val ProcessTriggerRowTagPrefix = "process-trigger-row:"
internal fun processTriggerRowTag(messageId: String): String = "$ProcessTriggerRowTagPrefix$messageId"

private val TriggerMinHeight = 48.dp
private val TriggerDividerThickness = 0.5.dp
private val ReducedMotionDotSize = 6.dp
private const val TriggerPulseMinAlpha = 0.38f
private const val TriggerPulseDurationMs = 900
private const val TriggerDividerAlpha = 0.45f

// 助手气泡顶部统一单行执行过程入口：
// - 无边框、无卡片套卡片、无阴影；下方有正文时仅留一条极轻 outlineVariant 发丝分割线；
// - 触控热区 >= 48dp；按压使用 DrawModifierNode pressScale（空闲零 RenderNode / graphicsLayer）；
// - 运行呼吸仅作用在主图标 tint，且严格响应 LocalReducedMotion（开启减动效时退回静态强调圆点+主图标）。
@Composable
internal fun ProcessTriggerRow(
    timeline: AssistantProcessTimeline,
    messageId: String,
    showBottomDivider: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val openSheet = LocalOpenProcessSheet.current
    val resolvedClick = onClick ?: remember(openSheet, messageId) {
        { openSheet?.invoke(messageId); Unit }
    }
    val running = timeline.hasRunningStep
    val reducedMotion = LocalReducedMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val label = processTimelineLabel(timeline)
    val icon = processTimelineIcon(timeline)
    val actionDesc = stringResource(R.string.chat_process_trigger_desc)

    val pulseAlpha = if (running && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "processTriggerPulse")
        val animated by transition.animateFloat(
            initialValue = TriggerPulseMinAlpha,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = TriggerPulseDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "processTriggerPulseAlpha",
        )
        animated
    } else {
        1f
    }

    val iconTint = when {
        running -> MaterialTheme.colorScheme.primary.copy(alpha = pulseAlpha)
        timeline.hasFailedStep -> MaterialTheme.textColors.danger
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val labelColor = when {
        running -> MaterialTheme.colorScheme.primary
        timeline.hasFailedStep -> MaterialTheme.textColors.danger
        else -> MaterialTheme.textColors.tertiary
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TriggerMinHeight)
                .minimumInteractiveComponentSize()
                .pressScale(interactionSource)
                .testTag(processTriggerRowTag(messageId))
                .semantics { contentDescription = "$actionDesc：$label" }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = resolvedClick,
                )
                .padding(vertical = Dimens.spacingS),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running && reducedMotion) {
                Box(
                    modifier = Modifier
                        .size(ReducedMotionDotSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
        }
        if (showBottomDivider) {
            HorizontalDivider(
                thickness = TriggerDividerThickness,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = TriggerDividerAlpha),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProcessTriggerRowPreview() {
    MioTheme {
        Column(Modifier.padding(Dimens.spacingM), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            ProcessTriggerRow(
                timeline = extractAssistantProcessTimeline(
                    listOf(
                        ChatMessagePart.Thinking("拆解问题", createdAt = 1_000L, finishedAt = 4_200L),
                        ChatMessagePart.Tool("web_search", "结果", running = false),
                    ),
                ),
                messageId = "m1",
                showBottomDivider = true,
                onClick = {},
            )
            ProcessTriggerRow(
                timeline = extractAssistantProcessTimeline(
                    listOf(
                        ChatMessagePart.Tool("read_file", "", running = true),
                    ),
                ),
                messageId = "m2",
                showBottomDivider = false,
                onClick = {},
            )
        }
    }
}
